package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.Matrix
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.env.AuroraAtmosphereFrame
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.EnvSample
import app.linkpoint.core.env.RegionWaterMeshConfig
import app.linkpoint.core.env.WaterGlint
import app.linkpoint.core.env.WaterRippleTierConfig
import app.linkpoint.core.env.WeatherFrame
import app.linkpoint.core.image.TextureBlockCompressor
import app.linkpoint.core.model.TerrainInfo
import app.linkpoint.core.scene.CategoryBeacon
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.ParticleBatchSet
import app.linkpoint.core.scene.ParticleParams
import app.linkpoint.core.scene.ParticleSprite
import app.linkpoint.core.scene.SpotProjector
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WaterPrimRender
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.core.terrain.TerrainComposition
import app.linkpoint.core.terrain.TerrainRebuildThrottle
import app.linkpoint.viewer.world.AdjacentTerrainHeights
import app.linkpoint.viewer.world.CloudShadingTier
import app.linkpoint.viewer.world.Lighting
import app.linkpoint.viewer.world.NativeBufferPool
import app.linkpoint.viewer.world.PreparedTerrainSliceKey
import app.linkpoint.viewer.world.TerrainLodPolicy
import app.linkpoint.viewer.world.TerrainPbrArrayFormatProfile
import app.linkpoint.viewer.world.TerrainPbrArrayUploader
import app.linkpoint.viewer.world.TerrainPbrLayerState
import app.linkpoint.viewer.world.TerrainPbrSliceCache
import app.linkpoint.viewer.world.TerrainSecondaryTrimCooldown
import app.linkpoint.viewer.world.createTerrainPbrStagingPool
import app.linkpoint.viewer.world.releaseTerrainPbrArrays
import app.linkpoint.viewer.world.resolveTerrainPbrArrayDimension
import app.linkpoint.viewer.world.resolveTerrainPbrSliceCacheMaxEntries
import app.linkpoint.viewer.world.shared.SharedTextureAnimPolicy
import app.linkpoint.viewer.world.shared.TextureColorSpace
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/**
 * Sky dome, 256x256 terrain heightmap + 4-band splat composition, animated region/prim water,
 * camera-facing billboard particles + 3D sky beacon, and orthographic worn HUD pass for the
 * OpenGL ES 3.0/2.0 viewer engine.
 */
class GlesEnvironmentPasses(
    internal val textures: GlesTextureCache,
    internal val isEs3: Boolean,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    internal val supportsSrgb8A8: Boolean = isEs3,
    internal val terrainArrayGlOps: GlesTerrainArrayGlOps = DefaultGlesTerrainArrayGlOps,
    terrainSliceCacheOverride: TerrainPbrSliceCache? = null,
    internal val allowGpuMipmapGeneration: Boolean = true,
    maxTerrainArrayDimension: Int = minOf(textures.maxTextureSize, textures.maxTextureDimension),
    internal val allowTerrainPbrArrays: Boolean = true,
    internal val blockCompressor: TextureBlockCompressor? = textures.blockCompressor,
) {
    internal var currentDeviceTier: DeviceTier = deviceTier

    internal val useTerrainPbrArrays: Boolean
        get() = isEs3 && allowTerrainPbrArrays && currentDeviceTier != DeviceTier.CONSTRAINED

    // ---- Sky dome ----
    internal var skyVbo = 0
    internal var skyIbo = 0
    internal var skyIndexCount = 0
    internal var skyVboBytes = 0L
    internal var skyIboBytes = 0L
    internal var horizonColor = floatArrayOf(0.55f, 0.72f, 0.92f)
    internal var zenithColor = floatArrayOf(0.18f, 0.36f, 0.74f)
    internal var horizonLinearColor = floatArrayOf(0.55f, 0.72f, 0.92f)
    internal var zenithLinearColor = floatArrayOf(0.18f, 0.36f, 0.74f)
    internal var sunDir = floatArrayOf(0.4f, 0.3f, 0.85f)
    internal var sunColor = floatArrayOf(1.0f, 0.95f, 0.85f)
    internal var sunLinearColor = floatArrayOf(1.0f, 0.95f, 0.85f)
    internal var sceneLightColor = floatArrayOf(1.0f, 0.95f, 0.85f)
    internal var moonDir = floatArrayOf(-0.4f, -0.3f, -0.85f)
    internal var cloudTint = floatArrayOf(0.95f, 0.96f, 0.98f, 0.45f)
    internal var starIntensity = 0f
    internal val eepSkyState = GlesEepSkyState()
    val hasActiveClouds: Boolean get() = eepSkyState.shouldDrawClouds
    internal var waterNormalId: UUID? = null
    internal var waterNormalGlId = 0
    internal var waterNormalFlipY = false
    internal var waterFresnel = floatArrayOf(0.4f, 0.25f)
    internal var waterWaveDirs = floatArrayOf(1.0f, 0.3f, 0.4f, 0.75f)
    internal var waterNormalScale = floatArrayOf(
        Env.DEFAULT_WATER.normalScale[0].toFloat(),
        Env.DEFAULT_WATER.normalScale[1].toFloat(),
        Env.DEFAULT_WATER.normalScale[2].toFloat(),
    )
    internal var waterRoughness = WaterGlint.glintRoughness(Env.DEFAULT_WATER.blurMultiplier).toFloat()
    internal val waterPassStateTracker = GlesWaterPassStateTracker()
    internal val waterPassUniformSink = GlWaterPassUniformSink()

    // ---- Terrain ----
    internal var terrainCompTex = 0
    internal var terrainCompTexSize = 0
    internal var terrainCompUploadBuffer: ByteBuffer? = null
    internal var terrainCompositionGlOps: GlesTerrainCompositionGlOps = DefaultGlesTerrainCompositionGlOps
    internal val terrainUploadPool =
        NativeBufferPool(
            minSlabBytes = 4 * 1024,
            maxRetainedSlabBytes = 128 * 1024,
            maxTotalRetainedBytes = 512L * 1024L,
        )
    internal val terrainChunkSink =
        object : GlesTerrainChunkSink<GlesMeshBuffer> {
            override fun chunkVertexCount(chunk: GlesMeshBuffer): Int = chunk.vertexCount

            override fun chunkIndexCount(chunk: GlesMeshBuffer): Int = chunk.indexCount

            override fun updateChunkVertices(
                chunk: GlesMeshBuffer,
                face: MeshFace,
            ): Boolean = GlesGeometryBuilder.updateStaticVertices(
                chunk,
                face,
                scratchPool = terrainUploadPool,
            )

            override fun uploadChunk(face: MeshFace): GlesMeshBuffer? = GlesGeometryBuilder.uploadStatic(
                face,
                dynamicUsage = true,
                isEs3 = isEs3,
                scratchPool = terrainUploadPool,
            )

            override fun destroyChunk(chunk: GlesMeshBuffer) {
                chunk.destroy()
            }

            override fun uploadComposition(
                size: Int,
                bytes: ByteArray,
                rect: TerrainComposition.DirtyRect,
                fullUpload: Boolean,
            ): Boolean = uploadTerrainComposition(size, bytes, rect, fullUpload)
        }
    internal val terrainChunkUpdater =
        GlesTerrainChunkUpdater(
            sink = terrainChunkSink,
            throttle = TerrainRebuildThrottle(),
            defaultStep = if (useTerrainPbrArrays) TerrainLodPolicy.STEP_FULL else TerrainLodPolicy.STEP_MEDIUM,
        )
    internal val neighborTerrains = HashMap<Long, GlesNeighborTerrain>()
    internal val detailGlIds = IntArray(4)
    internal val detailApplied = BooleanArray(4)
    internal val detailIds = arrayOfNulls<UUID>(4)
    internal val detailIsPreview = BooleanArray(4)
    internal val detailFlipY = BooleanArray(4)
    internal val resolvedDetailIdsScratch = MutableList(4) { FaceAppearance.NULL_ID }
    internal val es2Fallbacks: Array<FloatArray> = Array(4) { TerrainComposition.FALLBACK_COLORS[it].copyOf() }
    internal val es2BaseColorFactors: Array<FloatArray> = Array(4) { floatArrayOf(1f, 1f, 1f) }
    internal val es2EmissiveFactors: Array<FloatArray> = Array(4) { floatArrayOf(0f, 0f, 0f) }

    // ---- Terrain PBR 2D-Array Pipeline (ES 3.0) ----
    internal var terrainArrayMaxDimensionCap: Int =
        minOf(textures.maxTextureSize, maxTerrainArrayDimension.coerceAtLeast(1))
        private set
    internal var terrainPbrArrayDimension: Int =
        resolveTerrainPbrArrayDimension(deviceTier, terrainArrayMaxDimensionCap)
        private set
    internal var currentTerrainAnisotropy: Float = GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY
        private set
    internal val terrainPbrState: TerrainPbrLayerState = TerrainPbrLayerState()
    internal val secondaryTrimCooldown: TerrainSecondaryTrimCooldown = TerrainSecondaryTrimCooldown()
    internal var lastTerrainUpdateNanos: Long = 0L
    internal var hasTerrainUpdateNanos: Boolean = false
    internal val terrainPbrFormatProfile: TerrainPbrArrayFormatProfile =
        GlesTextureCompressionPolicy.selectTerrainPbrArrayFormatProfile(
            isEs3 = isEs3 && allowTerrainPbrArrays,
            supportsSrgb8A8 = supportsSrgb8A8,
            compressionProfile = textures.compressionProfile,
            compressorAvailable = blockCompressor != null,
            isSrgbSupported = textures::isCompressedSrgbSupported,
        )
    internal val terrainPbrStagingPool: NativeBufferPool = createTerrainPbrStagingPool(deviceTier)
    internal val terrainSliceCache: TerrainPbrSliceCache =
        terrainSliceCacheOverride ?: TerrainPbrSliceCache(
            dim = terrainPbrArrayDimension,
            maxEntries = resolveTerrainPbrSliceCacheMaxEntries(deviceTier),
            blockCompressor = blockCompressor,
            stagingPool = terrainPbrStagingPool,
        )
    internal val terrainPbrUploader: TerrainPbrArrayUploader<Int> =
        TerrainPbrArrayUploader(
            dim = terrainPbrArrayDimension,
            supportsRgba8Mipmaps = isEs3 && allowGpuMipmapGeneration,
            supportsSrgb8A8Mipmaps = isEs3 && allowGpuMipmapGeneration,
            stagingPool = terrainPbrStagingPool,
            formatProfile = terrainPbrFormatProfile,
            createTexture = { dim, mipPlan ->
                terrainArrayGlOps.createArrayTexture(
                    dim = dim,
                    levels = mipPlan.levels,
                    srgb = false,
                    anisotropy = effectiveCreateTerrainArrayAnisotropy(mipPlan.levels),
                )
            },
            createSrgbTexture = { dim, mipPlan ->
                terrainArrayGlOps.createArrayTexture(
                    dim = dim,
                    levels = mipPlan.levels,
                    srgb = supportsSrgb8A8,
                    anisotropy = effectiveCreateTerrainArrayAnisotropy(mipPlan.levels),
                )
            },
            createCompressedTexture = { dim, levels, pixelFormat, srgb, srgbHardwareDecode ->
                val colorSpace = if (srgb && srgbHardwareDecode) TextureColorSpace.SRGB else TextureColorSpace.LINEAR
                val internalFormat = requireNotNull(
                    GlesTextureCompressionPolicy.glCompressedInternalFormat(
                        format = pixelFormat,
                        colorSpace = colorSpace,
                        isEs3 = isEs3,
                        isSrgbSupported = textures::isCompressedSrgbSupported,
                    ),
                ) { "Missing GLES compressed internal format for $pixelFormat ($colorSpace)" }
                terrainArrayGlOps.createCompressedArrayTexture(
                    dim = dim,
                    levels = levels,
                    internalFormat = internalFormat,
                    anisotropy = effectiveCreateTerrainArrayAnisotropy(levels),
                )
            },
            bindTexture = { _, _ -> },
            uploadSlice = { texId, layer, level, width, height, buf, _, callback ->
                try {
                    terrainArrayGlOps.uploadSlice(texId, layer, level, width, height, buf)
                } finally {
                    callback.run()
                }
            },
            uploadCompressedSlice = { texId, layer, level, width, height, buf, pixelFormat, srgb, srgbHardwareDecode, sizeInBytes, _, callback ->
                try {
                    val colorSpace = if (srgb && srgbHardwareDecode) TextureColorSpace.SRGB else TextureColorSpace.LINEAR
                    val internalFormat = requireNotNull(
                        GlesTextureCompressionPolicy.glCompressedInternalFormat(
                            format = pixelFormat,
                            colorSpace = colorSpace,
                            isEs3 = isEs3,
                            isSrgbSupported = textures::isCompressedSrgbSupported,
                        ),
                    ) { "Missing GLES compressed internal format for $pixelFormat ($colorSpace)" }
                    terrainArrayGlOps.uploadCompressedSlice(
                        textureId = texId,
                        layer = layer,
                        level = level,
                        width = width,
                        height = height,
                        internalFormat = internalFormat,
                        sizeInBytes = sizeInBytes,
                        buffer = buf,
                    )
                } finally {
                    callback.run()
                }
            },
            generateMipmaps = { texId -> terrainArrayGlOps.generateMipmaps(texId) },
            destroyTexture = { texId -> terrainArrayGlOps.deleteTexture(texId) },
        )
    internal var defaultDetailArrayTex = 0
    internal var defaultNormalArrayTex = 0
    internal var defaultMrArrayTex = 0
    internal var defaultEmissiveArrayTex = 0
    internal var lastTerrainTextureCapabilityUrl: String? = null
    internal val uploadedTerrainSliceIds = ArrayList<UUID>(16)
    internal val uploadedTerrainPreparedKeys = HashSet<PreparedTerrainSliceKey>(16)
    internal var terrainTriplanarEnabled: Boolean = false
    internal var terrainTriplanarFadeStartMeters: Float = 0f
    internal var terrainTriplanarFadeEndMeters: Float = 0f

    // ---- Water ----
    internal val waterMeshController = GlesWaterMeshTierController(initialTier = deviceTier)
    internal var waterScaleAbove = 0.0299f
    internal var waterScaleBelow = 0.2f
    internal var waterRawFogDensity = 2f
    internal var waterFogModifier = 0.25
    internal var hasEnvironmentWaterFog = false
    internal val waterDisplacerRects = FloatArray(WaterPrimRender.MAX_DISPLACERS * 4)
    internal val waterDisplacerWakes = FloatArray(WaterPrimRender.MAX_DISPLACERS)
    internal var waterTerrainHeightTex = 0
    internal var waterTerrainHeightVersion = -1
    internal var waterTerrainHeightMinZ = 0f
    internal var waterTerrainHeightSpanZ = 1f
    internal var waterTerrainHeightBuf: ByteBuffer? = null
    internal val waterRippleField = GlesWaterRippleField()
    internal val waterModelMatrix = FloatArray(16).also { Matrix.setIdentityM(it, 0) }

    // ---- Particles + Sky Beacon (lazily allocated on first active draw) ----
    internal var effectCapacities = resolveGlesEffectBufferCapacities(deviceTier)
    internal var particleVbo = 0
    internal var particleIbo = 0
    internal var particleVboBytes = 0L
    internal var particleIboBytes = 0L
    internal val particleStride = GlesParticleBatchPacker.VERTEX_STRIDE_BYTES
    internal var maxParticles = effectCapacities.maxParticles
    internal var maxBeacons = effectCapacities.maxBeacons
    internal var particlePacker: GlesParticleBatchPacker? = null
    internal var particleData: ByteBuffer? = null
    internal var activeParticleTexFlipYLoc = -1
    internal var activeParticleUseSceneDepthLoc = -1
    internal var activeParticleFogModeLoc = -1
    internal var activeParticleUseSceneDepth = false
    internal var activeParticleCounters: GlesFrameCounters? = null
    internal val shouldRenderParticleTexture: (UUID) -> Boolean = { texId ->
        isParticleTextureReady(texId)
    }

    internal val particleDrawSink: GlesParticleDrawSink = createParticleDrawSink()

    // ---- World-Space Weather Precipitation Volume (lazily allocated on first active draw) ----
    internal var weatherVbo = 0
    internal var weatherIbo = 0
    internal var weatherVboBytes = 0L
    internal var weatherIboBytes = 0L
    internal var weatherDropCount = effectCapacities.maxWeatherDrops
    internal val weatherStride = GlesEffectBufferCapacities.WEATHER_VERTEX_STRIDE_BYTES // pos3f + uv2f + seed2f

    internal val particleCapacity: Int get() = maxParticles
    internal val beaconCapacity: Int get() = maxBeacons
    internal val weatherCapacity: Int get() = weatherDropCount
    internal val isParticleBuffersAllocated: Boolean
        get() = particleVbo != 0 || particleIbo != 0 || particleData != null || particlePacker != null
    internal val isWeatherBuffersAllocated: Boolean
        get() = weatherVbo != 0 || weatherIbo != 0

    // ---- Directional Sun/Moon Shadow Map (ES 3.0) ----
    internal var shadowPassGlOps: GlesShadowPassGlOps = DefaultGlesShadowPassGlOps
    internal var shadowFbo = 0
    internal var shadowDepthTex = 0
    internal var shadowDummyTex = 0
    internal var shadowSize = 0
    internal var shadowAtlasWidth = 0
    internal var shadowCascadeCount = 0
    internal var shadowDepthBytesPerPixel = 0
    internal val shadowLightView = FloatArray(16)
    internal val shadowLightViewScratch = FloatArray(16)
    internal val shadowLightProj = FloatArray(16)
    internal val shadowLightViewProj = FloatArray(16)
    internal val shadowLightViewFar = FloatArray(16)
    internal val shadowLightViewScratchFar = FloatArray(16)
    internal val shadowLightProjFar = FloatArray(16)
    internal val shadowLightViewProjFar = FloatArray(16)
    internal val shadowDepthClear = floatArrayOf(1.0f)
    internal val shadowUvScratch = FloatArray(DRAW_UV_SCRATCH_SIZE)
    internal val sunShadowDrawState = GlesDrawShadowState()
    internal val terrainIdentity = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    internal var shadowCacheValid = false
    internal var shadowFarCacheValid = false
    internal var shadowLastSnapX = Float.NaN
    internal var shadowLastSnapY = Float.NaN
    internal var shadowLastSnapZ = Float.NaN
    internal var shadowFarLastSnapX = Float.NaN
    internal var shadowFarLastSnapY = Float.NaN
    internal var shadowFarLastSnapZ = Float.NaN
    internal var shadowLastLightDirX = Float.NaN
    internal var shadowLastLightDirY = Float.NaN
    internal var shadowLastLightDirZ = Float.NaN
    internal var shadowLastStructuralVersion = Long.MIN_VALUE
    internal var shadowLastSize = 0
    internal var shadowLastHalfExtent = Float.NaN
    internal var shadowFarLastHalfExtent = Float.NaN
    internal var shadowNearHalfExtent = GLES_SUN_SHADOW_NEAR_HALF_EXTENT
    internal var shadowFarHalfExtent = GLES_SUN_SHADOW_FAR_HALF_EXTENT
    internal var shadowLastRenderTerrain = false
    internal var shadowFramesSinceLastRedraw = 0
    internal var shadowFarFramesSinceLastRedraw = 0
    internal val shadowCastersScratch = ArrayList<GlesDrawItem<GlesMeshBuffer>>(128)
    internal val shadowBatchScratch = GlesShadowBatchScratch<GlesMeshBuffer>()
    var shadowActiveThisFrame: Boolean = false
        internal set
    var shadowRedrawnThisFrame: Boolean = false
        internal set
    val shadowMapTexId: Int get() = shadowDepthTex
    val shadowMapSize: Int get() = shadowSize
    val shadowMapAtlasWidth: Int get() = if (shadowAtlasWidth > 0) shadowAtlasWidth else shadowSize
    val shadowMapCascadeCount: Int get() = shadowCascadeCount
    val shadowNearTexelWorld: Float
        get() = if (shadowSize > 0) (shadowNearHalfExtent * 2f) / shadowSize.toFloat() else 0f
    val shadowFarTexelWorld: Float
        get() = if (shadowSize > 0 && shadowCascadeCount >= 2) (shadowFarHalfExtent * 2f) / shadowSize.toFloat() else 0f
    internal val hasAllocatedShadowTargets: Boolean
        get() = shadowFbo != 0 || shadowDepthTex != 0 || projectorShadowPass.targetBytes > 0L
    internal val hasAllocatedTerrainPbrArrays: Boolean
        get() = terrainPbrUploader.detailArrayTex != null ||
            terrainPbrUploader.normalArrayTex != null ||
            terrainPbrUploader.mrArrayTex != null ||
            terrainPbrUploader.emissiveArrayTex != null ||
            defaultDetailArrayTex != 0 ||
            defaultNormalArrayTex != 0 ||
            defaultMrArrayTex != 0 ||
            defaultEmissiveArrayTex != 0
    internal val hasAllocatedWaterRippleField: Boolean
        get() {
            val ripples: GlesWaterRippleField? = waterRippleField
            return ripples != null && ripples.allocatedBytes > 0L
        }
    val shadowTargetBytes: Long
        get() = computeGlesShadowTargetBytes(
            hasShadowDepthTexture = shadowDepthTex != 0,
            width = shadowAtlasWidth.coerceAtLeast(shadowSize),
            height = shadowSize,
            depthBytesPerPixel = shadowDepthBytesPerPixel,
        ) + projectorShadowPass.targetBytes
    val estimatedGeometryBytes: Long
        get() {
            var terrainBytes = 0L
            val rootUpdater: GlesTerrainChunkUpdater<GlesMeshBuffer>? = terrainChunkUpdater
            rootUpdater?.forEachChunk { chunk ->
                terrainBytes += chunk.estimatedGpuBytes()
            }
            val neighbors: HashMap<Long, GlesNeighborTerrain>? = neighborTerrains
            if (neighbors != null && neighbors.isNotEmpty()) {
                for (nt in neighbors.values) {
                    val updater: GlesTerrainChunkUpdater<GlesMeshBuffer>? = nt.updater
                    updater?.forEachChunk { chunk ->
                        terrainBytes += chunk.estimatedGpuBytes()
                    }
                }
            }
            val waterCtrl: GlesWaterMeshTierController? = waterMeshController
            return computeGlesEnvironmentGeometryBytes(
                skyBytes = if (skyVbo != 0 || skyIbo != 0) skyVboBytes + skyIboBytes else 0L,
                waterPlaneBytes = waterCtrl?.totalBytes ?: 0L,
                terrainChunkBytes = terrainBytes,
                particleBufferBytes = if (particleVbo != 0 || particleIbo != 0) particleVboBytes + particleIboBytes else 0L,
                weatherBufferBytes = if (weatherVbo != 0 || weatherIbo != 0) weatherVboBytes + weatherIboBytes else 0L,
            )
        }

    /**
     * Resident GPU texture byte estimate for environment-owned textures: ES 3.0 4-layer terrain
     * PBR arrays (`terrainPbrUploader`), the 64x64 `GL_LUMINANCE` `waterTerrainHeightTex` (4 KiB),
     * the root `GL_LUMINANCE` `terrainCompTex` (1 Bpp), neighbor `GL_LUMINANCE` `compTex` maps
     * (1 Bpp), and the active `waterRippleField` RGBA texture. Zero-allocation when no neighbors
     * are present and null-safe against `Unsafe.allocateInstance` fixtures.
     */
    val estimatedGpuTextureBytes: Long
        get() {
            val uploader: TerrainPbrArrayUploader<Int>? = terrainPbrUploader
            var total = uploader?.estimatedGpuBytes ?: 0L
            if (waterTerrainHeightTex != 0) {
                total += WATER_TERRAIN_HEIGHT_BYTES
            }
            if (terrainCompTex != 0 && terrainCompTexSize > 0) {
                val dim = terrainCompTexSize.toLong()
                total += dim * dim
            }
            val neighbors: HashMap<Long, GlesNeighborTerrain>? = neighborTerrains
            if (neighbors != null && neighbors.isNotEmpty()) {
                for (nt in neighbors.values) {
                    if (nt.compTex != 0 && nt.compTexSize > 0) {
                        val dim = nt.compTexSize.toLong()
                        total += dim * dim
                    }
                }
            }
            val ripple: GlesWaterRippleField? = waterRippleField
            total += ripple?.allocatedBytes ?: 0L
            return total
        }
    val lightViewProjMatrix: FloatArray get() = shadowLightViewProj
    val lightViewProjFarMatrix: FloatArray get() = shadowLightViewProjFar

    /**
     * Returns the active sun shadow depth texture when shadows are active this frame, or lazily
     * allocates and returns the 1x1 depth-compare dummy texture on ES 3.0 when shadows are
     * inactive so `sampler2DShadow` uniforms never bind a color texture.
     */
    internal fun resolveBoundShadowMapTexId(): Int {
        if (shadowActiveThisFrame && shadowDepthTex != 0) return shadowDepthTex
        if (!isEs3) return 0
        if (shadowDummyTex == 0) {
            shadowDummyTex = createGlesShadowDummyTexture()
        }
        return shadowDummyTex
    }

    // ---- Dual-Slot Spot Projector Shadow Atlas (ES 3.0, 2 * slotSize x slotSize) ----
    internal val projectorShadowPass = GlesProjectorShadowPass(isEs3 = isEs3)
    val projectorShadowActiveThisFrame: Boolean get() = projectorShadowPass.activeThisFrame
    val projectorShadowRedrawnThisFrame: Boolean get() = projectorShadowPass.redrawnThisFrame
    val projectorShadowMapTexId: Int get() = projectorShadowPass.mapTexId
    val projectorShadowMapSize: Int get() = projectorShadowPass.mapSize
    val projectorShadowAtlasWidth: Int get() = projectorShadowPass.atlasWidth
    val projectorShadowAtlasHeight: Int get() = projectorShadowPass.atlasHeight
    val projectorShadowActiveSlotCount: Int get() = projectorShadowPass.activeSlotCount
    val projectorShadowViewProjMatrix: FloatArray get() = projectorShadowPass.viewProjMatrix

    val isTerrainReady: Boolean get() = terrainChunkUpdater.isReady
    val isCloudsActive: Boolean get() = cloudTint[3] > 0.02f
    val isStarsActive: Boolean get() = starIntensity > 0.02f

    fun initGpuResources() {
        buildSkyDome()
        buildWaterPlane()
        if (useTerrainPbrArrays) {
            ensureDefaultTerrainArrays()
        }
    }

    /**
     * Update hardware anisotropic filtering on all resident mipmapped ES 3.0 terrain PBR
     * `GL_TEXTURE_2D_ARRAY` handles when the clamped level changes, without recreating the GL
     * context. Returns `true` when the active anisotropy level changed.
     */
    fun setAnisotropy(requestedLevel: Float): Boolean {
        val clamped = GlesAnisotropyPolicy.clampAnisotropy(requestedLevel, textures.maxTextureAnisotropy)
        if (clamped == currentTerrainAnisotropy) return false
        currentTerrainAnisotropy = clamped
        if (!textures.supportsAnisotropy || !useTerrainPbrArrays || (!allowGpuMipmapGeneration && !terrainPbrFormatProfile.isAnyCompressed)) return true
        applyTerrainArrayAnisotropy(terrainPbrUploader.detailArrayTex, clamped)
        applyTerrainArrayAnisotropy(terrainPbrUploader.normalArrayTex, clamped)
        applyTerrainArrayAnisotropy(terrainPbrUploader.mrArrayTex, clamped)
        applyTerrainArrayAnisotropy(terrainPbrUploader.emissiveArrayTex, clamped)
        return true
    }

    private fun effectiveCreateTerrainArrayAnisotropy(levels: Int): Float = if (textures.supportsAnisotropy && levels > 1) {
        currentTerrainAnisotropy
    } else {
        GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY
    }

    private fun applyTerrainArrayAnisotropy(
        textureId: Int?,
        anisotropy: Float,
    ) {
        if (textureId != null && textureId != 0) {
            terrainArrayGlOps.setArrayTextureAnisotropy(textureId, anisotropy)
        }
    }

    /**
     * Recomputes tier-scaled particle, beacon, weather, and terrain texture dimension capacities
     * for [tier] and [maxTextureDimension], releasing any resident effect/staging buffers or
     * oversized terrain textures so the next active frame reallocates at the new limits.
     */
    @JvmOverloads
    fun updateDeviceTier(
        tier: DeviceTier,
        hasCurrentGlContext: Boolean = true,
        maxTextureDimension: Int = terrainArrayMaxDimensionCap,
    ) {
        val wasUsingTerrainPbrArrays = useTerrainPbrArrays
        val tierChanged = tier != currentDeviceTier
        val upgraded = tier.ordinal > currentDeviceTier.ordinal
        currentDeviceTier = tier
        val nowUsingTerrainPbrArrays = useTerrainPbrArrays
        waterMeshController.updateDeviceTier(tier)
        if (upgraded) {
            secondaryTrimCooldown.clear()
        }
        val next = resolveGlesEffectBufferCapacities(tier)
        effectCapacities = next
        maxParticles = next.maxParticles
        maxBeacons = next.maxBeacons
        weatherDropCount = next.maxWeatherDrops
        if (hasCurrentGlContext && tierChanged) {
            releaseParticleBuffers()
            releaseWeatherBuffers()
        }
        if (hasCurrentGlContext && tier == DeviceTier.CONSTRAINED) {
            releaseWaterRippleField()
        }
        val effectiveMaxDimension = minOf(textures.maxTextureSize, maxTextureDimension.coerceAtLeast(1))
        terrainArrayMaxDimensionCap = effectiveMaxDimension
        val prevDim = terrainPbrArrayDimension
        val nextDim = resolveTerrainPbrArrayDimension(tier, effectiveMaxDimension)
        terrainPbrArrayDimension = nextDim
        releaseTerrainStagingBuffers()
        if (wasUsingTerrainPbrArrays && !nowUsingTerrainPbrArrays) {
            secondaryTrimCooldown.clear()
            val nextCacheEntries = resolveTerrainPbrSliceCacheMaxEntries(tier)
            val _ = terrainSliceCache.updateConfig(nextDim, nextCacheEntries)
            terrainSliceCache.reset()
            terrainPbrUploader.updateDimension(nextDim)
            terrainPbrUploader.updateStagingLimits(tier)
            terrainPbrUploader.trimStagingPool()
            terrainPbrUploader.clearCpuSlices()
            if (hasCurrentGlContext) {
                releaseTerrainPbrArrays()
            }
            terrainPbrState.clearAll { textures.touch(it) }
            resetEs2TerrainDetailSlots(touchTextures = true)
        } else if (nowUsingTerrainPbrArrays) {
            val nextCacheEntries = resolveTerrainPbrSliceCacheMaxEntries(tier)
            val dimChanged = terrainSliceCache.updateConfig(nextDim, nextCacheEntries)
            terrainPbrUploader.updateDimension(nextDim)
            terrainPbrUploader.updateStagingLimits(tier)
            if (!wasUsingTerrainPbrArrays) {
                if (hasCurrentGlContext) {
                    ensureDefaultTerrainArrays()
                }
                resetEs2TerrainDetailSlots(touchTextures = true)
            } else if (dimChanged) {
                terrainPbrUploader.trimStagingPool()
                if (hasCurrentGlContext) {
                    releaseTerrainPbrArrayTextures()
                }
            }
        } else if (nextDim < prevDim) {
            for (i in detailIds.indices) {
                val id = detailIds[i] ?: continue
                val resident = textures.peekResident(id)
                if (resident != null &&
                    (maxOf(resident.width, resident.height) > nextDim || resident.targetMaxDimension > nextDim)
                ) {
                    val _ = textures.evictTexture(id)
                }
            }
            resetEs2TerrainDetailSlots(touchTextures = true)
        }
    }

    /** Releases particle/beacon GPU VBO/IBO and direct native staging memory. Safe when unallocated. */
    fun releaseParticleBuffers() {
        val bufs = intArrayOf(particleVbo, particleIbo).filter { it != 0 }.toIntArray()
        if (bufs.isNotEmpty()) {
            GLES20.glDeleteBuffers(bufs.size, bufs, 0)
        }
        particleVbo = 0
        particleIbo = 0
        particleVboBytes = 0L
        particleIboBytes = 0L
        particleData = null
        particlePacker = null
    }

    /** Releases weather precipitation GPU VBO/IBO buffers. Safe when unallocated. */
    fun releaseWeatherBuffers() {
        val bufs = intArrayOf(weatherVbo, weatherIbo).filter { it != 0 }.toIntArray()
        if (bufs.isNotEmpty()) {
            GLES20.glDeleteBuffers(bufs.size, bufs, 0)
        }
        weatherVbo = 0
        weatherIbo = 0
        weatherVboBytes = 0L
        weatherIboBytes = 0L
    }

    /**
     * Releases direct native ByteBuffer staging slabs used for terrain chunk VBO uploads,
     * splatmap composition uploads, and ES 3.0 PBR texture-array slice staging. Safe when
     * unallocated; all reallocate lazily on demand.
     */
    fun releaseTerrainStagingBuffers() {
        terrainCompUploadBuffer = null
        terrainUploadPool.clear()
        if (useTerrainPbrArrays) {
            terrainSliceCache.trim()
            terrainPbrUploader.trimStagingPool()
            terrainPbrUploader.clearCpuSlices()
        }
    }

    internal var legacySingleParticleBatch: ParticleBatchSet? = null

    internal val terrainStagingPoolPooledBytes: Long
        get() = terrainUploadPool.pooledBytes +
            (terrainCompUploadBuffer?.capacity()?.toLong() ?: 0L) +
            terrainPbrUploader.stagingPool.pooledBytes

    internal fun seedTerrainStagingBuffersForTest(
        compUploadBytes: Int = 1024,
        uploadPoolSlabBytes: Int = 8 * 1024,
    ) {
        if (compUploadBytes > 0) {
            terrainCompUploadBuffer = ByteBuffer.allocateDirect(compUploadBytes).order(ByteOrder.nativeOrder())
        }
        if (uploadPoolSlabBytes > 0) {
            terrainUploadPool.release(terrainUploadPool.acquire(uploadPoolSlabBytes))
        }
    }

    internal fun seedWaterTerrainHeightTextureForTest(texId: Int) {
        waterTerrainHeightTex = texId
    }

    fun trimTerrainMemory(
        tier: MemoryTrimTier,
        nowNanos: Long = lastTerrainUpdateNanosOrClock(),
    ) = trimTerrainMemoryImpl(tier = tier, nowNanos = nowNanos)

    fun resetTerrainPbrCaches() = resetTerrainPbrCachesImpl()

    fun resetTerrainForRegionChange() = resetTerrainForRegionChangeImpl()

    fun releaseTerrainPbrArrays() = releaseTerrainPbrArraysImpl()

    /** Deletes the resident GL water ripple texture and releases its CPU/native staging buffers. */
    fun releaseWaterRippleField() {
        val ripples: GlesWaterRippleField? = waterRippleField
        ripples?.destroy()
    }

    /**
     * Applies the per-frame resolved [RegionWaterMeshConfig] to the OpenGL ES region water mesh
     * controller, downgrading immediately to the flat quad under constrained runtime conditions
     * and debouncing recovery back to the 8-ring LOD grid.
     */
    fun updateWaterMeshPolicy(
        config: RegionWaterMeshConfig,
        hasCurrentGlContext: Boolean = true,
    ): Boolean = waterMeshController.updatePolicy(
        config = config,
        hasCurrentGlContext = hasCurrentGlContext,
    )

    fun updateEnvironment(
        sample: EnvSample,
        waterHeight: Float,
        camera: FloatArray,
        lighting: Lighting,
        timeSeconds: Float = Float.NaN,
        cloudsPaused: Boolean = false,
    ) = updateEnvironmentImpl(
        sample = sample,
        waterHeight = waterHeight,
        camera = camera,
        lighting = lighting,
        timeSeconds = timeSeconds,
        cloudsPaused = cloudsPaused,
    )

    internal fun updateTerrain(
        h: Heightmap,
        info: TerrainInfo?,
        gridX: Int,
        gridY: Int,
        nowNanos: Long,
        step: Int = if (useTerrainPbrArrays) TerrainLodPolicy.STEP_FULL else TerrainLodPolicy.STEP_MEDIUM,
        resolveMaterialBaseColor: ((UUID) -> UUID?)? = null,
        maxChunksPerFrame: Int = GlesTerrainChunkUpdater.DEFAULT_MAX_CHUNKS_PER_FRAME,
        camX: Float = Float.NaN,
        camY: Float = Float.NaN,
        camZ: Float = Float.NaN,
        effectiveLodFactor: Float = Float.NaN,
        budgetTier: app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor.BudgetTier =
            app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor.BudgetTier.FULL,
        minStep: Int = if (useTerrainPbrArrays) TerrainLodPolicy.STEP_FULL else TerrainLodPolicy.STEP_MEDIUM,
        requestMaterial: ((UUID) -> Unit)? = null,
        peekMaterial: ((UUID) -> GltfMaterial?)? = null,
        pbrEnabled: Boolean = true,
        textureCapabilityUrl: String? = null,
        useTriplanar: Boolean = terrainTriplanarEnabled,
        triplanarFadeStartMeters: Float = terrainTriplanarFadeStartMeters,
        triplanarFadeEndMeters: Float = terrainTriplanarFadeEndMeters,
        rlvaCameraTextureOverride: app.linkpoint.core.tools.RlvaCameraTextureOverride? = null,
        offsetX: Float = 0f,
        offsetY: Float = 0f,
        scaleX: Float = 1f,
        scaleY: Float = 1f,
        neighbors: AdjacentTerrainHeights? = null,
    ) = updateTerrainImpl(
        h = h,
        info = info,
        gridX = gridX,
        gridY = gridY,
        nowNanos = nowNanos,
        step = step,
        resolveMaterialBaseColor = resolveMaterialBaseColor,
        maxChunksPerFrame = maxChunksPerFrame,
        camX = camX,
        camY = camY,
        camZ = camZ,
        effectiveLodFactor = effectiveLodFactor,
        budgetTier = budgetTier,
        minStep = minStep,
        requestMaterial = requestMaterial,
        peekMaterial = peekMaterial,
        pbrEnabled = pbrEnabled,
        textureCapabilityUrl = textureCapabilityUrl,
        useTriplanar = useTriplanar,
        triplanarFadeStartMeters = triplanarFadeStartMeters,
        triplanarFadeEndMeters = triplanarFadeEndMeters,
        rlvaCameraTextureOverride = rlvaCameraTextureOverride,
        offsetX = offsetX,
        offsetY = offsetY,
        scaleX = scaleX,
        scaleY = scaleY,
        neighbors = neighbors,
    )

    internal fun updateNeighborTerrains(
        rootRegion: app.linkpoint.core.model.RegionInfo,
        rootHeightmap: Heightmap,
        worldRegions: app.linkpoint.core.RegionWorldStore,
        nowNanos: Long,
        camX: Float,
        camY: Float,
        camZ: Float,
        drawDistanceMeters: Float,
        effectiveLodFactor: Float,
        budgetTier: app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor.BudgetTier,
        maxChunksPerFrame: Int,
        batterySaverEnabled: Boolean = false,
        thermalThrottling: Boolean = false,
        gpuOverloaded: Boolean = false,
        memoryTrimSuppressed: Boolean = false,
    ) = updateNeighborTerrainsImpl(
        rootRegion = rootRegion,
        rootHeightmap = rootHeightmap,
        worldRegions = worldRegions,
        nowNanos = nowNanos,
        camX = camX,
        camY = camY,
        camZ = camZ,
        drawDistanceMeters = drawDistanceMeters,
        effectiveLodFactor = effectiveLodFactor,
        budgetTier = budgetTier,
        maxChunksPerFrame = maxChunksPerFrame,
        batterySaverEnabled = batterySaverEnabled,
        thermalThrottling = thermalThrottling,
        gpuOverloaded = gpuOverloaded,
        memoryTrimSuppressed = memoryTrimSuppressed,
    )

    fun drawSky(
        program: GlesProgram?,
        viewRotProj: FloatArray,
        timeSeconds: Float,
        aurora: AuroraAtmosphereFrame,
        directToneMap: Boolean = true,
        allowAurora: Boolean = true,
        counters: GlesFrameCounters? = null,
        cloudsProgram: GlesProgram? = null,
        cloudsPaused: Boolean = false,
        cloudShadingTier: CloudShadingTier = CloudShadingTier.LEGACY_SINGLE_TAP,
    ) = drawSkyImpl(
        program = program,
        viewRotProj = viewRotProj,
        timeSeconds = timeSeconds,
        aurora = aurora,
        directToneMap = directToneMap,
        allowAurora = allowAurora,
        counters = counters,
        cloudsProgram = cloudsProgram,
        cloudsPaused = cloudsPaused,
        cloudShadingTier = cloudShadingTier,
    )

    fun drawSkyClouds(
        program: GlesProgram?,
        viewRotProj: FloatArray,
        directToneMap: Boolean = true,
        counters: GlesFrameCounters? = null,
        cloudShadingTier: CloudShadingTier = CloudShadingTier.LEGACY_SINGLE_TAP,
    ) = drawSkyCloudsImpl(
        program = program,
        viewRotProj = viewRotProj,
        directToneMap = directToneMap,
        counters = counters,
        cloudShadingTier = cloudShadingTier,
    )

    fun drawTerrain(
        program: GlesProgram?,
        viewProj: FloatArray,
        lighting: Lighting,
        cameraPos: FloatArray,
        aurora: AuroraAtmosphereFrame,
        linearOutput: Boolean = false,
        frustumCuller: FrustumCuller? = null,
        maxDrawDistance: Float = Float.POSITIVE_INFINITY,
        uboReady: Boolean = false,
        lightCount: Int = 0,
        lightPosRange: FloatArray? = null,
        lightColorInt: FloatArray? = null,
        projectors: List<GlesActiveProjector> = emptyList(),
        projectorBuffers: GlesProjectorUniformBuffers? = null,
        counters: GlesFrameCounters? = null,
        skyIbl: GlesSkyIblManager? = null,
        iblAmbiance: Float = 1f,
        waterClipZ: Float = GlesUniformBuffers.NO_WATER_CLIP_Z,
        suppressUnderwaterCamFog: Boolean = false,
    ) = drawTerrainImpl(
        program = program,
        viewProj = viewProj,
        lighting = lighting,
        cameraPos = cameraPos,
        aurora = aurora,
        linearOutput = linearOutput,
        frustumCuller = frustumCuller,
        maxDrawDistance = maxDrawDistance,
        uboReady = uboReady,
        lightCount = lightCount,
        lightPosRange = lightPosRange,
        lightColorInt = lightColorInt,
        projectors = projectors,
        projectorBuffers = projectorBuffers,
        counters = counters,
        skyIbl = skyIbl,
        iblAmbiance = iblAmbiance,
        waterClipZ = waterClipZ,
        suppressUnderwaterCamFog = suppressUnderwaterCamFog,
    )

    internal fun evaluateSunShadowRedrawEligibility(
        depthProgram: GlesProgram?,
        lighting: Lighting,
        focusPos: Vec3,
        viewportWidth: Int,
        viewportHeight: Int,
        shadowDetail: Int,
        shadowResolutionScale: Float,
        batterySaverEnabled: Boolean,
        renderTerrain: Boolean,
        sunCascadeReduction: Int = 0,
        gpuOverloaded: Boolean = false,
        thermalThrottling: Boolean = false,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        structuralVersion: Long = 0L,
        hasDynamicSceneMotion: Boolean = false,
    ): GlesSunShadowEligibility = evaluateSunShadowRedrawEligibilityImpl(
        depthProgram = depthProgram,
        lighting = lighting,
        focusPos = focusPos,
        viewportWidth = viewportWidth,
        viewportHeight = viewportHeight,
        shadowDetail = shadowDetail,
        shadowResolutionScale = shadowResolutionScale,
        batterySaverEnabled = batterySaverEnabled,
        renderTerrain = renderTerrain,
        sunCascadeReduction = sunCascadeReduction,
        gpuOverloaded = gpuOverloaded,
        thermalThrottling = thermalThrottling,
        deviceTier = deviceTier,
        structuralVersion = structuralVersion,
        hasDynamicSceneMotion = hasDynamicSceneMotion,
    )

    fun renderSunShadowMap(
        depthProgram: GlesProgram?,
        riggedDepthProgram: GlesProgram?,
        maskedDepthProgram: GlesProgram? = null,
        maskedRiggedDepthProgram: GlesProgram? = null,
        depthInstancedProgram: GlesProgram? = null,
        maskedDepthInstancedProgram: GlesProgram? = null,
        whiteTextureId: Int = 0,
        elapsedSeconds: Float = 0f,
        nowNanos: Long = 0L,
        uniformBuffers: GlesUniformBuffers,
        uboReady: Boolean,
        opaqueItems: List<GlesDrawItem<GlesMeshBuffer>>,
        lighting: Lighting,
        focusPos: Vec3,
        viewportWidth: Int,
        viewportHeight: Int,
        shadowDetail: Int,
        shadowResolutionScale: Float,
        batterySaverEnabled: Boolean,
        renderTerrain: Boolean,
        sunCascadeReduction: Int = 0,
        gpuOverloaded: Boolean = false,
        thermalThrottling: Boolean = false,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        structuralVersion: Long = 0L,
        hasDynamicSceneMotion: Boolean = false,
        counters: GlesFrameCounters? = null,
        cameraPosX: Float = Float.NaN,
        cameraPosY: Float = Float.NaN,
        cameraPosZ: Float = Float.NaN,
        textureAnimFrameIndex: Long = 0L,
        textureAnimStepDivisor: Int = SharedTextureAnimPolicy.FULL_STEP_DIVISOR,
        maxTextureAnimDistanceMeters: Float = Float.POSITIVE_INFINITY,
        allowRedraw: Boolean = true,
    ) = renderSunShadowMapImpl(
        depthProgram = depthProgram,
        riggedDepthProgram = riggedDepthProgram,
        maskedDepthProgram = maskedDepthProgram,
        maskedRiggedDepthProgram = maskedRiggedDepthProgram,
        depthInstancedProgram = depthInstancedProgram,
        maskedDepthInstancedProgram = maskedDepthInstancedProgram,
        whiteTextureId = whiteTextureId,
        elapsedSeconds = elapsedSeconds,
        nowNanos = nowNanos,
        uniformBuffers = uniformBuffers,
        uboReady = uboReady,
        opaqueItems = opaqueItems,
        lighting = lighting,
        focusPos = focusPos,
        viewportWidth = viewportWidth,
        viewportHeight = viewportHeight,
        shadowDetail = shadowDetail,
        shadowResolutionScale = shadowResolutionScale,
        batterySaverEnabled = batterySaverEnabled,
        renderTerrain = renderTerrain,
        sunCascadeReduction = sunCascadeReduction,
        gpuOverloaded = gpuOverloaded,
        thermalThrottling = thermalThrottling,
        deviceTier = deviceTier,
        structuralVersion = structuralVersion,
        hasDynamicSceneMotion = hasDynamicSceneMotion,
        counters = counters,
        cameraPosX = cameraPosX,
        cameraPosY = cameraPosY,
        cameraPosZ = cameraPosZ,
        textureAnimFrameIndex = textureAnimFrameIndex,
        textureAnimStepDivisor = textureAnimStepDivisor,
        maxTextureAnimDistanceMeters = maxTextureAnimDistanceMeters,
        allowRedraw = allowRedraw,
    )

    internal fun evaluateProjectorShadowRedrawEligibility(
        depthProgram: GlesProgram?,
        primaryProjector: SpotProjector?,
        secondaryProjector: SpotProjector? = null,
        shadowDetail: Int,
        shadowResolutionScale: Float = 1f,
        batterySaverEnabled: Boolean,
        renderTerrain: Boolean,
        allowSpotShadows: Boolean = true,
        sunCascadeReduction: Int = 0,
        gpuOverloaded: Boolean = false,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        structuralVersion: Long = 0L,
        hasDynamicSceneMotion: Boolean = false,
    ): GlesProjectorShadowEligibility = evaluateProjectorShadowRedrawEligibilityImpl(
        depthProgram = depthProgram,
        primaryProjector = primaryProjector,
        secondaryProjector = secondaryProjector,
        shadowDetail = shadowDetail,
        shadowResolutionScale = shadowResolutionScale,
        batterySaverEnabled = batterySaverEnabled,
        renderTerrain = renderTerrain,
        allowSpotShadows = allowSpotShadows,
        sunCascadeReduction = sunCascadeReduction,
        gpuOverloaded = gpuOverloaded,
        deviceTier = deviceTier,
        structuralVersion = structuralVersion,
        hasDynamicSceneMotion = hasDynamicSceneMotion,
    )

    fun renderProjectorShadowMap(
        depthProgram: GlesProgram?,
        riggedDepthProgram: GlesProgram?,
        maskedDepthProgram: GlesProgram? = null,
        maskedRiggedDepthProgram: GlesProgram? = null,
        depthInstancedProgram: GlesProgram? = null,
        maskedDepthInstancedProgram: GlesProgram? = null,
        whiteTextureId: Int = 0,
        elapsedSeconds: Float = 0f,
        nowNanos: Long = 0L,
        uniformBuffers: GlesUniformBuffers,
        uboReady: Boolean,
        opaqueItems: List<GlesDrawItem<GlesMeshBuffer>>,
        primaryProjector: SpotProjector?,
        secondaryProjector: SpotProjector? = null,
        shadowDetail: Int,
        shadowResolutionScale: Float = 1f,
        batterySaverEnabled: Boolean,
        renderTerrain: Boolean,
        allowSpotShadows: Boolean = true,
        sunCascadeReduction: Int = 0,
        gpuOverloaded: Boolean = false,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        structuralVersion: Long = 0L,
        hasDynamicSceneMotion: Boolean = false,
        counters: GlesFrameCounters? = null,
        cameraPosX: Float = Float.NaN,
        cameraPosY: Float = Float.NaN,
        cameraPosZ: Float = Float.NaN,
        textureAnimFrameIndex: Long = 0L,
        textureAnimStepDivisor: Int = SharedTextureAnimPolicy.FULL_STEP_DIVISOR,
        maxTextureAnimDistanceMeters: Float = Float.POSITIVE_INFINITY,
        allowRedraw: Boolean = true,
    ) = renderProjectorShadowMapImpl(
        depthProgram = depthProgram,
        riggedDepthProgram = riggedDepthProgram,
        maskedDepthProgram = maskedDepthProgram,
        maskedRiggedDepthProgram = maskedRiggedDepthProgram,
        depthInstancedProgram = depthInstancedProgram,
        maskedDepthInstancedProgram = maskedDepthInstancedProgram,
        whiteTextureId = whiteTextureId,
        elapsedSeconds = elapsedSeconds,
        nowNanos = nowNanos,
        uniformBuffers = uniformBuffers,
        uboReady = uboReady,
        opaqueItems = opaqueItems,
        primaryProjector = primaryProjector,
        secondaryProjector = secondaryProjector,
        shadowDetail = shadowDetail,
        shadowResolutionScale = shadowResolutionScale,
        batterySaverEnabled = batterySaverEnabled,
        renderTerrain = renderTerrain,
        allowSpotShadows = allowSpotShadows,
        sunCascadeReduction = sunCascadeReduction,
        gpuOverloaded = gpuOverloaded,
        deviceTier = deviceTier,
        structuralVersion = structuralVersion,
        hasDynamicSceneMotion = hasDynamicSceneMotion,
        counters = counters,
        cameraPosX = cameraPosX,
        cameraPosY = cameraPosY,
        cameraPosZ = cameraPosZ,
        textureAnimFrameIndex = textureAnimFrameIndex,
        textureAnimStepDivisor = textureAnimStepDivisor,
        maxTextureAnimDistanceMeters = maxTextureAnimDistanceMeters,
        allowRedraw = allowRedraw,
    )

    fun updateWaterRipples(
        avatarX: Float,
        avatarY: Float,
        avatarZ: Float,
        waterHeight: Float,
        dtSeconds: Float,
        config: WaterRippleTierConfig,
    ) = updateWaterRipplesImpl(
        avatarX = avatarX,
        avatarY = avatarY,
        avatarZ = avatarZ,
        waterHeight = waterHeight,
        dtSeconds = dtSeconds,
        config = config,
    )

    fun drawWater(
        program: GlesProgram?,
        viewProj: FloatArray,
        waterHeight: Float,
        timeSeconds: Float,
        lighting: Lighting,
        cameraPos: FloatArray,
        waterPrims: Collection<GlesWaterPrimRenderer.GlesPrimWater>,
        linearOutput: Boolean = false,
        frustumCuller: FrustumCuller? = null,
        viewMatrix: FloatArray? = null,
        viewportWidth: Int = 1,
        viewportHeight: Int = 1,
        cameraNear: Float = 0.25f,
        cameraFar: Float = 512f,
        refractColorTexId: Int = 0,
        refractDepthTexId: Int = 0,
        planarReflectionTexId: Int = 0,
        planarReflectionMatrix: FloatArray? = null,
        planarReflectionMaxLod: Float = 0f,
        regionDisplacers: List<WaterPrimRender.DisplacerCutGeometry> = emptyList(),
        counters: GlesFrameCounters? = null,
        underwaterCameraZ: Float = cameraPos[2],
        waterPrimEffectsEnabled: Boolean = true,
    ) = drawWaterImpl(
        program = program,
        viewProj = viewProj,
        waterHeight = waterHeight,
        timeSeconds = timeSeconds,
        lighting = lighting,
        cameraPos = cameraPos,
        waterPrims = waterPrims,
        linearOutput = linearOutput,
        frustumCuller = frustumCuller,
        viewMatrix = viewMatrix,
        viewportWidth = viewportWidth,
        viewportHeight = viewportHeight,
        cameraNear = cameraNear,
        cameraFar = cameraFar,
        refractColorTexId = refractColorTexId,
        refractDepthTexId = refractDepthTexId,
        planarReflectionTexId = planarReflectionTexId,
        planarReflectionMatrix = planarReflectionMatrix,
        planarReflectionMaxLod = planarReflectionMaxLod,
        regionDisplacers = regionDisplacers,
        counters = counters,
        underwaterCameraZ = underwaterCameraZ,
        waterPrimEffectsEnabled = waterPrimEffectsEnabled,
    )

    fun drawParticlesAndBeacon(
        program: GlesProgram?,
        viewProj: FloatArray,
        sprites: List<ParticleSprite>,
        beacon: WorldBeacon?,
        rx: Float,
        ry: Float,
        rz: Float,
        ux: Float,
        uy: Float,
        uz: Float,
        maxSpritesTotal: Int = maxParticles,
        linearOutput: Boolean = false,
        categoryBeacons: List<CategoryBeacon> = emptyList(),
        beaconHalfWidth: Float = 0.22f,
        cameraPos: FloatArray? = null,
        lighting: Lighting? = null,
        bloomStrength: Float = 0f,
    ) = drawParticlesAndBeaconImpl(
        program = program,
        viewProj = viewProj,
        sprites = sprites,
        beacon = beacon,
        rx = rx,
        ry = ry,
        rz = rz,
        ux = ux,
        uy = uy,
        uz = uz,
        maxSpritesTotal = maxSpritesTotal,
        linearOutput = linearOutput,
        categoryBeacons = categoryBeacons,
        beaconHalfWidth = beaconHalfWidth,
        cameraPos = cameraPos,
        lighting = lighting,
        bloomStrength = bloomStrength,
    )

    fun drawParticlesAndBeacon(
        program: GlesProgram?,
        viewProj: FloatArray,
        particleBatches: ParticleBatchSet,
        beacon: WorldBeacon?,
        rx: Float,
        ry: Float,
        rz: Float,
        ux: Float,
        uy: Float,
        uz: Float,
        maxSpritesTotal: Int = maxParticles,
        linearOutput: Boolean = false,
        categoryBeacons: List<CategoryBeacon> = emptyList(),
        beaconHalfWidth: Float = 0.22f,
        frustumCuller: FrustumCuller? = null,
        cameraPos: FloatArray? = null,
        lighting: Lighting? = null,
        bloomStrength: Float = 0f,
        counters: GlesFrameCounters? = null,
        aurora: AuroraAtmosphereFrame? = null,
        viewportWidth: Int = 1,
        viewportHeight: Int = 1,
        cameraNear: Float = 0.25f,
        cameraFar: Float = 512f,
        sceneDepthTexId: Int = 0,
        softFadeDistance: Float = app.linkpoint.viewer.world.ParticleBatch.DEFAULT_SOFT_FADE_DISTANCE_METERS,
        objectUpdateBlips: List<app.linkpoint.core.scene.ObjectUpdateBlip> = emptyList(),
        nowNanos: Long = 0L,
    ) = drawParticlesAndBeaconImpl(
        program = program,
        viewProj = viewProj,
        particleBatches = particleBatches,
        beacon = beacon,
        rx = rx,
        ry = ry,
        rz = rz,
        ux = ux,
        uy = uy,
        uz = uz,
        maxSpritesTotal = maxSpritesTotal,
        linearOutput = linearOutput,
        categoryBeacons = categoryBeacons,
        beaconHalfWidth = beaconHalfWidth,
        frustumCuller = frustumCuller,
        cameraPos = cameraPos,
        lighting = lighting,
        bloomStrength = bloomStrength,
        counters = counters,
        aurora = aurora,
        viewportWidth = viewportWidth,
        viewportHeight = viewportHeight,
        cameraNear = cameraNear,
        cameraFar = cameraFar,
        sceneDepthTexId = sceneDepthTexId,
        softFadeDistance = softFadeDistance,
        objectUpdateBlips = objectUpdateBlips,
        nowNanos = nowNanos,
    )

    fun drawWeatherPrecip(
        program: GlesProgram?,
        viewProj: FloatArray,
        frame: WeatherFrame,
        cameraPos: FloatArray,
        timeSeconds: Float,
        maxDropCount: Int = weatherDropCount,
        linearOutput: Boolean = false,
        counters: GlesFrameCounters? = null,
        waterHeight: Float = Float.NEGATIVE_INFINITY,
    ) = drawWeatherPrecipImpl(
        program = program,
        viewProj = viewProj,
        frame = frame,
        cameraPos = cameraPos,
        timeSeconds = timeSeconds,
        maxDropCount = maxDropCount,
        linearOutput = linearOutput,
        counters = counters,
        waterHeight = waterHeight,
    )

    /**
     * Release the directional sun shadow framebuffer and depth texture to reclaim VRAM while
     * keeping other environment resources alive for lazy reallocation on the next active pass.
     * Must be called while the EGL context is current.
     */
    fun releaseShadowTargets() {
        destroyShadowResources()
        projectorShadowPass.destroyResources()
    }

    /** Record all texture UUIDs currently bound to terrain detail and water normal-map samplers. */
    fun collectActiveTextures(out: MutableSet<UUID>) {
        if (useTerrainPbrArrays) {
            terrainPbrState.collectActiveTextures(out)
        } else {
            for (i in 0..3) {
                if (detailApplied[i]) {
                    detailIds[i]?.let { out += it }
                }
            }
        }
        waterNormalId?.let { out += it }
        eepSkyState.collectActiveTextures(out)
    }

    fun onBeforeDestroyTexture(
        oldGlId: Int,
        replacementGlId: Int?,
    ) {
        val replacementFlipY = replacementGlId?.takeIf { it != 0 }?.let { textures.isTopDownGlId(it) } ?: false
        val replacementIsSrgb = replacementGlId?.takeIf { it != 0 }?.let { textures.isSrgbGlId(it) } ?: false
        handleGlesTerrainDetailTextureDestroy(
            oldGlId = oldGlId,
            replacementGlId = replacementGlId,
            detailGlIds = detailGlIds,
            detailApplied = detailApplied,
            detailIds = detailIds,
            detailIsPreview = detailIsPreview,
            detailFlipY = detailFlipY,
            replacementFlipY = replacementFlipY,
        )
        if (oldGlId != 0 && waterNormalGlId == oldGlId) {
            val validReplacement = replacementGlId?.takeIf { it != 0 }
            waterNormalGlId = validReplacement ?: 0
            waterNormalFlipY = if (validReplacement != null) replacementFlipY else false
            if (validReplacement == null) {
                waterNormalId = null
            }
        }
        eepSkyState.onBeforeDestroyTexture(
            oldGlId = oldGlId,
            replacementGlId = replacementGlId,
            replacementIsSrgb = replacementIsSrgb,
            replacementFlipY = replacementFlipY,
        )
    }

    /** Drop stale texture UUID and GL handle state after `EGL_CONTEXT_LOST` without issuing GL delete calls. */
    fun handleContextLost() {
        terrainChunkUpdater.handleContextLost()
        for (nt in neighborTerrains.values) {
            nt.handleContextLost()
        }
        neighborTerrains.clear()
        terrainCompTex = 0
        terrainCompTexSize = 0
        terrainCompUploadBuffer = null
        terrainUploadPool.clear()
        secondaryTrimCooldown.clear()
        // Context lost: detach handles without issuing glDeleteTextures, even if useTerrainPbrArrays is now false.
        val _ = terrainPbrUploader.detachArrays()
        terrainSliceCache.trim()
        terrainPbrUploader.trimStagingPool()
        terrainPbrUploader.clearCpuSlices()
        terrainPbrState.clearAll()
        defaultDetailArrayTex = 0
        defaultNormalArrayTex = 0
        defaultMrArrayTex = 0
        defaultEmissiveArrayTex = 0
        resetEs2TerrainDetailSlots(touchTextures = false)
        eepSkyState.clearForContextLost()
        waterNormalId = null
        waterNormalGlId = 0
        waterNormalFlipY = false
        waterTerrainHeightTex = 0
        waterTerrainHeightVersion = -1
        waterTerrainHeightMinZ = 0f
        waterTerrainHeightSpanZ = 1f
        waterTerrainHeightBuf = null
        waterRippleField.handleContextLost()
        shadowFbo = 0
        shadowDepthTex = 0
        shadowDummyTex = 0
        shadowSize = 0
        shadowAtlasWidth = 0
        shadowCascadeCount = 0
        shadowDepthBytesPerPixel = 0
        shadowActiveThisFrame = false
        skyVbo = 0
        skyIbo = 0
        skyVboBytes = 0L
        skyIboBytes = 0L
        waterMeshController.handleContextLost()
        projectorShadowPass.resetContextLost()
        particleVbo = 0
        particleIbo = 0
        particleVboBytes = 0L
        particleIboBytes = 0L
        particleData = null
        particlePacker = null
        weatherVbo = 0
        weatherIbo = 0
        weatherVboBytes = 0L
        weatherIboBytes = 0L
        invalidateShadowCache()
    }

    fun destroy() {
        destroyShadowResources()
        if (shadowDummyTex != 0) {
            GLES20.glDeleteTextures(1, intArrayOf(shadowDummyTex), 0)
            shadowDummyTex = 0
        }
        projectorShadowPass.destroyResources()
        terrainChunkUpdater.destroy()
        destroyNeighborTerrains()
        if (terrainCompTex != 0) {
            GLES20.glDeleteTextures(1, intArrayOf(terrainCompTex), 0)
            terrainCompTex = 0
        }
        terrainCompTexSize = 0
        terrainCompUploadBuffer = null
        terrainUploadPool.clear()
        secondaryTrimCooldown.clear()
        releaseTerrainPbrArrayTextures()
        terrainSliceCache.clear()
        terrainPbrUploader.destroy()
        terrainPbrState.clearAll { textures.touch(it) }
        releaseDefaultTerrainArrays()
        resetEs2TerrainDetailSlots(touchTextures = true)
        eepSkyState.clearForDestroy { textures.touch(it) }
        waterNormalId?.let { textures.touch(it) }
        waterNormalId = null
        waterNormalGlId = 0
        waterNormalFlipY = false
        releaseWaterTerrainHeightTexture()
        waterRippleField.destroy()
        releaseParticleBuffers()
        releaseWeatherBuffers()
        waterMeshController.destroy()
        val bufs =
            intArrayOf(skyVbo, skyIbo)
                .filter {
                    it !=
                        0
                }.toIntArray()
        if (bufs.isNotEmpty()) GLES20.glDeleteBuffers(bufs.size, bufs, 0)
        skyVbo = 0
        skyIbo = 0
        skyVboBytes = 0L
        skyIboBytes = 0L
    }

    companion object {
        internal const val WATER_TERRAIN_HEIGHT_DIM: Int = 64
        internal const val WATER_TERRAIN_HEIGHT_BYTES: Long =
            WATER_TERRAIN_HEIGHT_DIM.toLong() * WATER_TERRAIN_HEIGHT_DIM.toLong()
        internal val DEFAULT_PARTICLE_LIGHT_DIR = floatArrayOf(0f, 0f, 1f)
        internal val DEFAULT_PARTICLE_LIGHT_COLOR = floatArrayOf(1f, 1f, 1f)
        internal val DEFAULT_PARTICLE_AMBIENT_COLOR = floatArrayOf(0.35f, 0.35f, 0.35f)
        internal val DEFAULT_PARTICLE_FOG_COLOR = floatArrayOf(0.55f, 0.65f, 0.78f)
        internal val DEFAULT_PARTICLE_CAMERA_POS = floatArrayOf(0f, 0f, 0f)
        internal const val DEFAULT_PARTICLE_WATER_HEIGHT: Float = -1000f
        internal const val PARTICLE_FOG_MODE_DISABLED: Float = 0f
        internal const val PARTICLE_FOG_MODE_ALPHA: Float = 1f
        internal const val PARTICLE_FOG_MODE_ADDITIVE: Float = 2f
        internal const val PARTICLE_SOFT_FADE_DISABLED: Float = 0f
        internal const val PARTICLE_SOFT_FADE_ALPHA: Float = 1f
        internal const val PARTICLE_SOFT_FADE_RGB_AND_ALPHA: Float = 2f
        internal const val STANDARD_PARTICLE_BLEND_SRC: Int = GLES20.GL_SRC_ALPHA
        const val STANDARD_PARTICLE_BLEND_DST: Int = GLES20.GL_ONE_MINUS_SRC_ALPHA

        /**
         * Decouples `PSYS_PART_EMISSIVE_MASK` (fullbright unlit shading) from additive blending:
         * standard sprites always use alpha blending (`GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA`).
         */
        fun resolveStandardParticleBlendDstFactor(
            @Suppress("UNUSED_PARAMETER") emissive: Boolean,
        ): Int = STANDARD_PARTICLE_BLEND_DST

        /** Maps an LSL `PSYS_PART_BF_*` constant to its exact OpenGL ES `glBlendFunc` factor. */
        internal fun lslBlendFactorToGl(lslFactor: Int, fallback: Int): Int = when (lslFactor) {
            ParticleParams.BF_ONE -> GLES20.GL_ONE
            ParticleParams.BF_ZERO -> GLES20.GL_ZERO
            ParticleParams.BF_DEST_COLOR -> GLES20.GL_DST_COLOR
            ParticleParams.BF_SOURCE_COLOR -> GLES20.GL_SRC_COLOR
            ParticleParams.BF_ONE_MINUS_DEST_COLOR -> GLES20.GL_ONE_MINUS_DST_COLOR
            ParticleParams.BF_ONE_MINUS_SOURCE_COLOR -> GLES20.GL_ONE_MINUS_SRC_COLOR
            ParticleParams.BF_SOURCE_ALPHA -> GLES20.GL_SRC_ALPHA
            ParticleParams.BF_ONE_MINUS_SOURCE_ALPHA -> GLES20.GL_ONE_MINUS_SRC_ALPHA
            else -> fallback
        }

        /** Resolves the exact OpenGL ES source blend factor from a packed [blendMode]. */
        internal fun resolveParticleBlendSrcFactor(blendMode: Int): Int = lslBlendFactorToGl(ParticleParams.unpackBlendFuncSource(blendMode), STANDARD_PARTICLE_BLEND_SRC)

        /** Resolves the exact OpenGL ES destination blend factor from a packed [blendMode]. */
        internal fun resolveParticleBlendDstFactor(blendMode: Int): Int = lslBlendFactorToGl(ParticleParams.unpackBlendFuncDest(blendMode), STANDARD_PARTICLE_BLEND_DST)

        /**
         * Classifies a particle batch's fog mode from its packed LSL [blendMode]:
         * additive destination (`GL_ONE`) uses transmittance-only fog so sparks/flames attenuate
         * cleanly without adding bright fog quads; standard alpha batches mix toward fog color.
         */
        internal fun resolveParticleFogMode(blendMode: Int): Float = if (resolveParticleBlendDstFactor(blendMode) == GLES20.GL_ONE) {
            PARTICLE_FOG_MODE_ADDITIVE
        } else {
            PARTICLE_FOG_MODE_ALPHA
        }

        /**
         * Classifies a particle batch's soft depth fade mode from [useSceneDepth] and its packed
         * LSL [blendMode]: `GL_ONE` source batches ignore source alpha during blending, so both
         * `outCol.rgb` and `outCol.a` are attenuated; all other source factors fade alpha only.
         */
        internal fun resolveParticleSoftFadeMode(useSceneDepth: Boolean, blendMode: Int): Float = when {
            !useSceneDepth -> PARTICLE_SOFT_FADE_DISABLED
            resolveParticleBlendSrcFactor(blendMode) == GLES20.GL_ONE -> PARTICLE_SOFT_FADE_RGB_AND_ALPHA
            else -> PARTICLE_SOFT_FADE_ALPHA
        }
    }
}
