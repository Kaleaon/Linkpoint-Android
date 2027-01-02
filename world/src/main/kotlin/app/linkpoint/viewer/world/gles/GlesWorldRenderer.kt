package app.linkpoint.viewer.world.gles

import android.content.Context
import android.os.Process
import android.view.Choreographer
import android.view.Surface
import android.view.SurfaceHolder
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.diagnostics.FramePerformanceTelemetry
import app.linkpoint.core.diagnostics.MouselookSelfVisibility
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.diagnostics.SceneDiagnosticsSnapshot
import app.linkpoint.core.diagnostics.TextureConsoleSnapshot
import app.linkpoint.core.env.AuroraAtmosphere
import app.linkpoint.core.env.AuroraAtmosphereFrame
import app.linkpoint.core.env.AuroraRenderSettings
import app.linkpoint.core.env.EnvSample
import app.linkpoint.core.env.WeatherFrame
import app.linkpoint.core.env.WeatherSettings
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.scene.AdaptiveExposure
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.AnimFetcher
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarPose
import app.linkpoint.core.scene.AvatarPoseState
import app.linkpoint.core.scene.AvatarPoser
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.BounceLight
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.CategoryBeaconCollector
import app.linkpoint.core.scene.CinematicLookComparisonState
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.FoliageMeshGenerator
import app.linkpoint.core.scene.FovLodSyncDebouncer
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.core.scene.GriefGuardCoordinator
import app.linkpoint.core.scene.LegacyMaterialFetcher
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.LocalReflectionProbeAmbiance
import app.linkpoint.core.scene.MaterialFetcher
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.MeshOccluderProxyBox
import app.linkpoint.core.scene.MeshSkinner
import app.linkpoint.core.scene.ObjectUpdateBlip
import app.linkpoint.core.scene.ParticleBatchSet
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.PredictiveTexturePreloader
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Sculpt
import app.linkpoint.core.scene.SculptFetcher
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.core.terrain.HeightmapSnapshot
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.AvatarPbrMaterialsMode
import app.linkpoint.viewer.world.BoundedGpuGeometryCache
import app.linkpoint.viewer.world.DevicePowerDisplayMonitor
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.GlesRiggedMeshCacheKey
import app.linkpoint.viewer.world.Lighting
import app.linkpoint.viewer.world.LocalBoxProbeBindingLogic
import app.linkpoint.viewer.world.MultiHudState
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.RenderPerformanceHintController
import app.linkpoint.viewer.world.RenderSettingBounds
import app.linkpoint.viewer.world.SurfaceCallbackPolicy
import app.linkpoint.viewer.world.ThermalHeadroomTier
import app.linkpoint.viewer.world.VSyncDecision
import app.linkpoint.viewer.world.VSyncMode
import app.linkpoint.viewer.world.VirtualWorldNode
import app.linkpoint.viewer.world.WorldRenderEngine
import app.linkpoint.viewer.world.WorldRenderOptimization
import app.linkpoint.viewer.world.WorldStats
import app.linkpoint.viewer.world.WorldSurfaceView
import app.linkpoint.viewer.world.effectiveWorldLodFactor
import app.linkpoint.viewer.world.recomputeMemoryBudgetForDeviceTier
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.BackgroundFramePrepWorker
import app.linkpoint.viewer.world.shared.DiffuseTransmissionPackCache
import app.linkpoint.viewer.world.shared.FlexiScratchBuffers
import app.linkpoint.viewer.world.shared.FramePacingTelemetry
import app.linkpoint.viewer.world.shared.FreezeFrameClock
import app.linkpoint.viewer.world.shared.MainThreadMarshal
import app.linkpoint.viewer.world.shared.RendererScratchLifecycleCoordinator
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedAvatarRevealCoordinator
import app.linkpoint.viewer.world.shared.SharedFlexiblePrimPolicy
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import app.linkpoint.viewer.world.shared.SharedGeometryKey
import app.linkpoint.viewer.world.shared.SharedParticleStepCoordinator
import app.linkpoint.viewer.world.shared.SharedPredictivePreloadCoordinator
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SharedSurfaceFrameRateApplier
import app.linkpoint.viewer.world.shared.SharedWaterPrimSyncCache
import app.linkpoint.viewer.world.shared.SplitClearcoatPackCache
import app.linkpoint.viewer.world.shared.SplitSheenPackCache
import app.linkpoint.viewer.world.shared.SplitSpecularPackCache
import app.linkpoint.viewer.world.shared.SplitTransmissionThicknessPackCache
import app.linkpoint.viewer.world.shared.ThrottledPssSampler
import app.linkpoint.viewer.world.shared.WindowFrameMetricsBridge
import app.linkpoint.viewer.world.shouldAllowStereoPreviewForRenderer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Clean-room Lumiya-inspired OpenGL ES 3.0 (with automatic ES 2.0 fallback) 3D renderer for
 * Linkpoint. Implements [WorldRenderEngine] with full parity for prims, LLMesh, sculpts,
 * rigged avatars (GPU bone palette on ES 3.0 + CPU fallback), Animesh, ARC JellyDolls,
 * WindLight/EEP sky, terrain splatmap, animated water & water prims, particles, 3D beacon,
 * worn orthographic HUDs, 3D picking, TalkBack virtual nodes, and full scene diagnostics.
 */
class GlesWorldRenderer(
    internal val context: Context,
    session: ViewerSession,
    meshes: MeshFetcher,
    internal val textureFetcher: TextureFetcher,
    sculpts: SculptFetcher,
    internal val materialFetcher: MaterialFetcher? = null,
    animFetcher: AnimFetcher? = null,
    internal val predictivePreloader: PredictiveTexturePreloader = PredictiveTexturePreloader(),
    sharedPool: SharedRenderResourcePool = SharedRenderResourcePool(),
    internal val legacyMaterialFetcher: LegacyMaterialFetcher? = null,
    memoryBudgetProfile: MemoryBudgetProfile = MemoryBudgetProfile.forAndroidContext(context),
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    multiHudState: MultiHudState = MultiHudState(
        minScale = HUD_SCALE_MIN,
        maxScale = HUD_SCALE_MAX,
        maxOffset = HUD_OFFSET_MAX,
    ),
    onHudStateMutated: (immediate: Boolean) -> Unit = {},
) : app.linkpoint.viewer.world.BaseWorldRenderEngine(
    session = session,
    meshes = meshes,
    sculpts = sculpts,
    sharedPool = sharedPool,
    memoryBudgetProfile = memoryBudgetProfile,
    deviceTier = deviceTier,
    multiHudState = multiHudState,
    onHudStateMutated = onHudStateMutated,
    pickerThreadName = "linkpoint-gles-picker",
    initialForceSync = true,
    initialCameraPose = CameraPose(Vec3(122f, 128f, 32f), Vec3(128f, 128f, 30f), Vec3(0f, 0f, 1f)),
),
    SurfaceHolder.Callback,
    Choreographer.FrameCallback {
    override val backend: RenderEngineBackend = RenderEngineBackend.OPENGL_ES

    init {
        projectedLabels.renderMetadataStringsProvider = {
            app.linkpoint.viewer.world.shared.RenderMetadataOverlayStrings.fromContext(context)
        }
    }

    internal val glContext = GlesContextManager()

    internal val legacyBumpCache = GlesLegacyBumpCache(stagingPool = sharedPool.textureStagingPool)
    internal val splitSpecularPackCache: SplitSpecularPackCache
        get() = sharedPool.splitSpecularPackCache
    internal val splitSpecularGpuCache = GlesSplitSpecularCache(
        maxEntries = memoryBudgetProfile.gpuSplitSpecularCacheEntries,
        maxBytes = memoryBudgetProfile.gpuSplitSpecularCacheBytes,
        stagingPool = sharedPool.textureStagingPool,
    )
    internal val splitTransmissionThicknessPackCache: SplitTransmissionThicknessPackCache
        get() = sharedPool.splitTransmissionThicknessPackCache
    internal val splitTransmissionThicknessGpuCache = GlesSplitTransmissionThicknessCache(
        maxEntries = memoryBudgetProfile.gpuSplitTransmissionThicknessCacheEntries,
        maxBytes = memoryBudgetProfile.gpuSplitTransmissionThicknessCacheBytes,
        stagingPool = sharedPool.textureStagingPool,
    )
    internal val splitClearcoatPackCache: SplitClearcoatPackCache
        get() = sharedPool.splitClearcoatPackCache
    internal val splitClearcoatGpuCache = GlesSplitClearcoatCache.fromBudget(
        budget = memoryBudgetProfile,
        stagingPool = sharedPool.textureStagingPool,
    )
    internal val splitSheenPackCache: SplitSheenPackCache
        get() = sharedPool.splitSheenPackCache
    internal val splitSheenGpuCache = GlesSplitSheenCache.fromBudget(
        budget = memoryBudgetProfile,
        stagingPool = sharedPool.textureStagingPool,
    )
    internal val diffuseTransmissionPackCache: DiffuseTransmissionPackCache
        get() = sharedPool.diffuseTransmissionPackCache
    internal val diffuseTransmissionGpuCache = GlesDiffuseTransmissionCache(
        maxEntries = memoryBudgetProfile.gpuDiffuseTransmissionCacheEntries,
        maxBytes = memoryBudgetProfile.gpuDiffuseTransmissionCacheBytes,
        stagingPool = sharedPool.textureStagingPool,
    )
    internal var softwareRendererCaps: GlesSoftwareRendererCapabilities = GlesSoftwareRendererCapabilities.HARDWARE_DEFAULT
    internal val useEs3Pipeline: Boolean
        get() = glContext.isEs3 && softwareRendererCaps.allowEs3ShaderPipeline
    internal val _gpuSkinningSupportedState = MutableStateFlow<Boolean?>(null)
    override val gpuSkinningSupportedState: StateFlow<Boolean?> = _gpuSkinningSupportedState.asStateFlow()
    internal var shaders: GlesShaderLibrary? = null
    internal val uniformBuffers = GlesUniformBuffers()
    internal val drawShadowState = GlesDrawShadowState()

    @Volatile
    internal var textures: GlesTextureCache? = null
    internal var envPasses: GlesEnvironmentPasses? = null
    internal var skyIblManager: GlesSkyIblManager? = null
    internal var lastAppliedDynamicSkyIbl: Boolean? = null
    internal var lastAppliedStaticSkyIbl: Boolean? = null
    internal var lastAllowedDynamicSkyIblRebuild: Boolean? = null
    internal var enclosingLocalProbeObj: SimObject? = null
    internal val localProbeAmbiance = LocalReflectionProbeAmbiance()
    internal val localProbeCrossFade = GlesLocalProbeCrossFade()
    internal var localProbeCapturePass: GlesLocalProbeCapturePass? = null
    internal var planarMirrorPass: GlesPlanarMirrorPass? = null
    internal var activeLocalProbeTexId: Int = 0
    internal var activeLocalProbeUniforms: LocalBoxProbeBindingLogic.BoxProbeUniforms? = null
    internal val filteredOpaqueBatchScratch = GlesOpaqueBatchScratch<GlesMeshBuffer>()
    internal val occlusionViewProj = FloatArray(16)
    internal var occlusionViewProjValid: Boolean = false
    internal val occlusionPbrAlphaResolver: (SimObject, Int) -> AlphaMode? = ::resolvePbrAlphaModeNoFetch
    internal val occlusionTextureAlphaResolver: (UUID) -> Boolean? = { id -> textures?.peekHasAlpha(id) }
    internal val occlusionMeshProxyBoxResolver: (UUID) -> MeshOccluderProxyBox? = { id -> meshes.peekOccluderProxyBox(id) }
    internal var cachedHeightmapSnapshot: HeightmapSnapshot? = null
    internal var cachedHeightmapSnapshotVersion: Int = -1
    internal var offscreenReflectionPassActive: Boolean = false
    internal var lastFrameDtSeconds: Float = 0f
    internal var lastItemMirrorActive: Boolean = false
    internal val parcelOverlayRenderer = GlesParcelOverlayRenderer()
    internal val physicsOverlayRenderer = GlesPhysicsOverlayRenderer(session, meshes)
    internal val arrayGhostOverlayRenderer = GlesArrayGhostOverlayRenderer()
    internal val parcelHighlightOverlayRenderer = GlesParcelHighlightOverlayRenderer(session)
    internal val renderMetadataOverlayRenderer = GlesRenderMetadataOverlayRenderer(session)
    internal val objectUpdateBlipScratch = ArrayList<ObjectUpdateBlip>(64)

    @Volatile
    internal var pendingWireframeBufferEvict: Boolean = false

    @Volatile
    internal var pendingWireframeCacheRefresh: Boolean = false
    internal val requestTerrainMaterial: (UUID) -> Unit = { matId ->
        val _ = materialFetcher?.request(matId)
    }
    internal val peekTerrainMaterial: (UUID) -> GltfMaterial? = { matId ->
        materialFetcher?.peek(matId)
    }
    internal var hudPass: GlesHudPass? = null
    internal var hudStreamPollAllowed: Boolean = false
    internal var hudMediaFrameCreatedThisFrame: Boolean = false
    internal var postBloomPass: GlesPostBloomPass? = null
    internal var waterReflectionPass: GlesWaterPlanarReflectionPass? = null
    internal val reflectionCulling = GlesPlanarReflectionCullingState()
    internal val offscreenPassCoordinator = GlesOffscreenPassCoordinator()
    internal var lastMonoRenderWidth: Int = 0
    internal var lastMonoRenderHeight: Int = 0
    internal var lastMonoLinearSceneOutput: Boolean = false
    internal val avatarTracker = SharedAvatarPoseCoordinator(animFetcher)
    internal val avatarRevealCoordinator = SharedAvatarRevealCoordinator()
    internal val pendingRiggedAttachmentOwners = HashSet<Long>()
    internal val lighting = Lighting()
    internal var latestEnvSample: EnvSample = session.environment.value.sample(System.currentTimeMillis() / 1000.0)
    internal var latestAuroraFrame: AuroraAtmosphereFrame =
        AuroraAtmosphere.evaluate(
            sample = latestEnvSample,
            cameraPose = CameraPose(Vec3(128f, 120f, 24f), Vec3(128f, 128f, 22f)),
            aspectRatio = 1f,
            waterHeight = 20f,
            timeSeconds = 0f,
        )

    internal var lastRegionHandle = 0L
    internal val firstFrameGate = app.linkpoint.viewer.world.FirstFrameSignalGate()
    internal val regionFirstFrameGate = app.linkpoint.viewer.world.RegionFirstFrameSignalGate()
    internal val drawn = HashMap<Long, GlesDrawnObject>()
    internal val neighborDrawn = HashMap<app.linkpoint.viewer.world.shared.RegionObjectKey, GlesDrawnObject>()
    internal val neighborTrimCooldown = app.linkpoint.viewer.world.shared.NeighborTrimCooldown()
    internal val neighborSceneStructuralVersions = HashMap<Long, Long>()
    internal val dynamicDrawnIndex = GlesDynamicDrawnIndex()
    internal val animatedDrawnIds: MutableSet<Long> get() = dynamicDrawnIndex.animatedDrawnIds
    internal val flexDrawnIds: MutableSet<Long> get() = dynamicDrawnIndex.flexDrawnIds
    internal val flexiScratch = FlexiScratchBuffers()
    internal val cpuSkinScratch = MeshSkinner.CpuSkinScratch()
    internal val ownerTransformCache = SharedAvatarPoseCoordinator.OwnerTransformCache()
    internal val attachmentTransformScratch = SharedAvatarPoseCoordinator.AttachmentWorldTransformScratch()
    internal val scratchTx = FloatArray(16)
    internal val posedBoundsScratch = FloatArray(MeshSkinner.POSED_BOUNDS_SCRATCH_SIZE)
    internal val animeshCullRadii = HashMap<Long, Float>()
    internal val animeshCullRadiusLookup: (Long) -> Float? = { animeshCullRadii[it] }
    internal var initialPaletteScratch: FloatArray? = null
    internal var flexiFrameCounter = 0L
    internal var texAnimFrameCounter = 0L
    internal var currentTexAnimFrameIndex = 0L
    internal var currentTexAnimStepDivisor = app.linkpoint.viewer.world.shared.SharedTextureAnimPolicy.FULL_STEP_DIVISOR
    internal var currentMaxTexAnimDistanceMeters = Float.POSITIVE_INFINITY
    internal val glesFlexiVertexUploader = GlesDynamicGeometryStepper.FlexiVertexUploader {
            buf,
            vertexCount,
            positions,
            normals,
            uvs,
            boundsMinMax,
            indices,
            tangentsScratch,
            bitangentsScratch,
        ->
        val _ = GlesGeometryBuilder.updateStaticVertices(
            buffer = buf,
            vertexCount = vertexCount,
            positions = positions,
            normals = normals,
            uvs = uvs,
            outBoundsMinMax = boundsMinMax,
            scratchPool = sharedPool.geometryScratchPool,
            indices = indices,
            tangentsScratch = tangentsScratch,
            bitangentsScratch = bitangentsScratch,
        )
    }
    internal var readyAttachmentsVersion: Long = 0L
    internal val primCache = BoundedGpuGeometryCache<PrimCacheKey, GlesMeshBuffer>(
        maxEntries = memoryBudgetProfile.gpuPrimCacheEntries,
        maxEstimatedBytes = memoryBudgetProfile.gpuPrimCacheBytes,
        estimateFaceBytes = GlesMeshBuffer::estimatedGpuBytes,
    )
    internal val foliageCache = BoundedGpuGeometryCache<SharedGeometryKey.Foliage, GlesMeshBuffer>(
        maxEntries = memoryBudgetProfile.gpuFoliageCacheEntries,
        maxEstimatedBytes = memoryBudgetProfile.gpuFoliageCacheBytes,
        estimateFaceBytes = GlesMeshBuffer::estimatedGpuBytes,
    )
    internal val meshCache = BoundedGpuGeometryCache<MeshCacheKey, GlesMeshBuffer>(
        maxEntries = memoryBudgetProfile.gpuMeshCacheEntries,
        maxEstimatedBytes = memoryBudgetProfile.gpuMeshCacheBytes,
        estimateFaceBytes = GlesMeshBuffer::estimatedGpuBytes,
    )
    internal val riggedCompactedActiveJoints = HashMap<GlesRiggedMeshCacheKey, List<IntArray?>>()
    internal val riggedMeshCompactedActiveJoints = HashMap<GlesRiggedMeshCacheKey, IntArray>()
    internal var jellyDollSilhouetteBufs: List<GlesMeshBuffer>? = null
    internal val pendingRetiredJellyDollSilhouetteBufs: MutableSet<GlesMeshBuffer> =
        DeferredSharedBufferRetirement.newPendingSet()
    internal val riggedMeshCache = BoundedGpuGeometryCache<GlesRiggedMeshCacheKey, GlesMeshBuffer>(
        maxEntries = memoryBudgetProfile.gpuRiggedMeshCacheEntries,
        maxEstimatedBytes = memoryBudgetProfile.gpuRiggedMeshCacheBytes,
        estimateFaceBytes = GlesMeshBuffer::estimatedGpuBytes,
        onEvictKey = {
            val _ = riggedCompactedActiveJoints.remove(it)
            val _ = riggedMeshCompactedActiveJoints.remove(it)
        },
    )
    internal val sculptCache = BoundedGpuGeometryCache<SharedGeometryKey.Sculpt, GlesMeshBuffer>(
        maxEntries = memoryBudgetProfile.gpuSculptCacheEntries,
        maxEstimatedBytes = memoryBudgetProfile.gpuSculptCacheBytes,
        estimateFaceBytes = GlesMeshBuffer::estimatedGpuBytes,
    )
    internal val particleStepCoordinator = SharedParticleStepCoordinator()
    internal val waterPrimRenderer = GlesWaterPrimRenderer(
        scratchPool = sharedPool.geometryScratchPool,
        onTouchReleasedTexture = { textures?.touch(it) },
    )
    internal val waterPrimSyncCache = SharedWaterPrimSyncCache(
        includeDisplacers = true,
        computeUnderwater = true,
    )
    internal val scratchWaterWallItems = ArrayList<GlesDrawItem<GlesMeshBuffer>>()
    internal var waterHiddenLocalIds: Set<Long> = emptySet()
    internal val activeLights = ArrayList<GlesLightUniform>()
    internal val activeProjectors = ArrayList<GlesActiveProjector>()
    internal var lastBudgetedLightIds = LongArray(app.linkpoint.viewer.world.shared.LocalLightBudgeter.DEFAULT_GLES_MAX_LOCAL_LIGHTS)
    internal var lastBudgetedLightCount = 0
    internal var lastActiveProjectorIds = LongArray(GlesShaderCatalog.MAX_SPOT_PROJECTORS)
    internal var lastActiveProjectorCount = 0
    internal val projectorUniformBuffers = GlesProjectorUniformBuffers()
    internal val lightSyncGate = app.linkpoint.core.scene.LightSyncGate()
    internal val lightEntriesScratch = ArrayList<GlesLightSceneEntry>()
    internal val lightCandidatesScratch = ArrayList<Pair<Long, GlesLightUniform>>()
    internal val _studioLightThermalCapActive = MutableStateFlow(false)
    override val studioLightThermalCapActive: StateFlow<Boolean> =
        _studioLightThermalCapActive.asStateFlow()
    internal val _liveDofFocusDistanceMeters = MutableStateFlow(CinematicLookSettings.DEFAULT.dofFocusDistanceMeters)
    override val liveDofFocusDistanceMeters: StateFlow<Float> =
        _liveDofFocusDistanceMeters.asStateFlow()
    internal var appliedDofFocusDistanceMeters: Float = Float.NaN

    // ---- Camera & settings contract ----
    @Volatile override var dynamicSkyIbl: Boolean = true

    @Volatile override var backgroundWarmupEnabled: Boolean = true

    @Volatile override var pocketModeEnabled: Boolean = false

    @Volatile override var shadowDetail: Int = 1

    /** User shadow detail, hard-gated to 0 where shadow mapping cannot run. */
    internal val effectiveShadowDetail: Int
        get() = if (softwareRendererCaps.allowShadowMaps) shadowDetail else 0

    @Volatile override var shadowResolutionScale: Float = 1f

    @Volatile override var glowOn: Boolean = true

    @Volatile override var bounceLightLevel: Int = 0

    @Volatile override var adaptiveExposureEnabled: Boolean = false

    @Volatile internal var es2WindowMsaaReconcileDirty: Boolean = false

    @Volatile internal var es2WindowMsaaCooldownBypassRequested: Boolean = false
    internal val es2WindowMsaaRecoveryCooldown = Es2WindowMsaaRecoveryCooldown()
    internal var lastObservedEs2MsaaThermalThrottling: Boolean = false
    internal var lastObservedEs2MsaaConserveBudget: Boolean = false

    @Volatile override var antiAliasingMode: app.linkpoint.viewer.world.AntiAliasingMode =
        app.linkpoint.viewer.world.AntiAliasingMode.DEFAULT
        set(value) {
            if (field != value) {
                field = value
                es2WindowMsaaCooldownBypassRequested = true
                es2WindowMsaaReconcileDirty = true
            }
        }

    @Volatile override var ssaoQuality: app.linkpoint.viewer.world.SsaoQuality =
        app.linkpoint.viewer.world.SsaoQuality.DEFAULT

    @Volatile override var ssrEnabled: Boolean = false

    @Volatile override var basePresetLevel: Int = app.linkpoint.viewer.world.RenderSettingBounds.DEFAULT_BASE_PRESET_LEVEL
        set(value) {
            field = app.linkpoint.viewer.world.RenderSettingBounds.clampBasePresetLevel(value)
        }

    @Volatile override var anisotropyLevel: Float = app.linkpoint.viewer.world.RenderSettingBounds.DEFAULT_ANISOTROPY_LEVEL
        set(value) {
            field = app.linkpoint.viewer.world.RenderSettingBounds.clampAnisotropyLevel(value)
        }

    @Volatile override var terrainTriplanarEnabled: Boolean = false

    @Volatile override var volumetricCloudsEnabled: Boolean = false

    @Volatile override var softShadowPcssEnabled: Boolean = false

    @Volatile override var effectsBudgetTier: app.linkpoint.viewer.world.EffectsBudgetTier =
        app.linkpoint.viewer.world.EffectsBudgetTier.DEFAULT

    @Volatile override var pbrMaterialsEnabled: Boolean = true

    @Volatile override var pbrAutoDisabledForVulkan: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                forceSync = true
            }
        }

    @Volatile override var avatarLodFactor: Float = app.linkpoint.viewer.world.RenderSettingBounds.DEFAULT_AVATAR_LOD_FACTOR
        set(value) {
            val clamped = app.linkpoint.viewer.world.RenderSettingBounds.clampAvatarLodFactor(value)
            if (field != clamped) {
                field = clamped
                forceSync = true
            }
        }

    @Volatile override var avatarPbrMaterialsMode: AvatarPbrMaterialsMode = AvatarPbrMaterialsMode.DEFAULT
        set(value) {
            if (field != value) {
                field = value
                forceSync = true
            }
        }

    @Volatile override var avatarDrawDistanceMeters: Float = app.linkpoint.viewer.world.RenderSettingBounds.DEFAULT_AVATAR_DRAW_DISTANCE_METERS
        set(value) {
            val clamped = app.linkpoint.viewer.world.RenderSettingBounds.clampAvatarDrawDistance(value)
            if (field != clamped) {
                field = clamped
                forceSync = true
            }
        }

    @Volatile override var maxAttachmentsPerAvatar: Int = app.linkpoint.viewer.world.RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO
        set(value) {
            val clamped = app.linkpoint.viewer.world.RenderSettingBounds.clampMaxAttachmentsPerAvatar(value)
            if (field != clamped) {
                field = clamped
                forceSync = true
            }
        }

    internal fun effectivePbrMaterialsEnabled(): Boolean = pbrMaterialsEnabled && deviceTier != DeviceTier.CONSTRAINED

    @Volatile override var renderAttachedLights: Boolean = app.linkpoint.viewer.world.RenderSettingBounds.DEFAULT_RENDER_ATTACHED_LIGHTS
        set(value) {
            if (field != value) {
                field = value
                forceSync = true
            }
        }

    @Volatile override var maxLocalLights: Int = app.linkpoint.viewer.world.RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO
        set(value) {
            val clamped = app.linkpoint.viewer.world.RenderSettingBounds.clampMaxLocalLights(value)
            if (field != clamped) {
                field = clamped
                forceSync = true
            }
        }

    internal fun resolveAvatarQualityPolicy(
        budget: app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor.BudgetSnapshot = currentBudget,
    ): app.linkpoint.viewer.world.shared.AvatarQualityResolution = app.linkpoint.viewer.world.shared.SharedAvatarQualityPolicy.resolve(
        tierPolicy = RenderTierPolicy.forTier(deviceTier),
        budget = budget,
        worldLodFactor = lodFactor,
        userAvatarLodFactor = avatarLodFactor,
        worldPbrMaterialsEnabled = effectivePbrMaterialsEnabled(),
        userAvatarPbrMaterialsMode = avatarPbrMaterialsMode,
        worldDrawDistanceMeters = drawDistanceMeters,
        userAvatarDrawDistanceMeters = avatarDrawDistanceMeters,
        rlvaMaxAvatarDistanceMeters = rlvaMaxAvatarDistanceMeters,
        userMaxAttachmentsPerAvatar = maxAttachmentsPerAvatar,
        batterySaverEnabled = effectiveBatterySaver,
        thermalProtectionActive = appliedThermalTier == app.linkpoint.viewer.world.ThermalHeadroomTier.THROTTLED,
        pbrAutoDisabledForVulkan = pbrAutoDisabledForVulkan,
    )

    internal fun isPbrEnabledForObject(o: SimObject): Boolean {
        if (deviceTier == DeviceTier.CONSTRAINED) return false
        val attachRoot = session.scene.attachmentRoot(o)
        return if (attachRoot != null && !AttachmentPoint.isHud(attachRoot.attachmentPoint)) {
            resolveAvatarQualityPolicy().avatarPbrEnabled
        } else {
            effectivePbrMaterialsEnabled()
        }
    }

    @Volatile override var gpuSkinningEnabled: Boolean = true

    internal var lastA11ySyncFingerprint: Int = 0
    internal var lastA11ySyncNanos: Long = 0L

    @Volatile override var drawDistanceMeters: Float = WorldRenderOptimization.DEFAULT_DRAW_DISTANCE_METERS
        set(value) {
            val clamped = WorldRenderOptimization.clampDrawDistance(value)
            if (field != clamped) {
                field = clamped
                forceSync = true
            }
        }

    @Volatile override var maxDrawnObjects: Int = WorldRenderOptimization.DEFAULT_DRAWN_OBJECTS
        set(value) {
            val clamped = WorldRenderOptimization.clampMaxObjects(value)
            if (field != clamped) {
                field = clamped
                forceSync = true
            }
        }

    @Volatile override var lodFactor: Float = WorldRenderOptimization.DEFAULT_LOD_FACTOR
        set(value) {
            val clamped = WorldRenderOptimization.clampLodFactor(value)
            if (field != clamped) {
                field = clamped
                forceSync = true
            }
        }

    /** Mirror of Second Life's `IgnoreFOVZoomForLODs` (false = scale mesh LOD by camera FOV zoom). */
    @Volatile override var ignoreFovZoomForLods: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                forceSync = true
            }
        }

    internal val fovLodSyncDebouncer = FovLodSyncDebouncer()

    override var avatarPhysicsDetail: Float
        get() = avatarTracker.avatarPhysicsDetail
        set(value) {
            avatarTracker.avatarPhysicsDetail = value
        }

    @Volatile
    override var maxNonImpostorAvatars: Int = RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO
        set(value) {
            val clamped = RenderSettingBounds.clampMaxNonImpostorAvatars(value)
            if (field != clamped) {
                field = clamped
                forceSync = true
            }
        }

    @Volatile override var dynamicResolutionEnabled: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                renderScaleDirty = true
            }
        }

    @Volatile override var batterySaverEnabled: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                displayPowerMonitor.updateAppBatterySaver(value)
                vsyncDirty = true
                renderScaleDirty = true
                es2WindowMsaaReconcileDirty = true
                val _ = framePacing.resetOnLifecycleTransition(resetRenderedTimestamp = true, resetLoadState = false)
            }
        }

    @Volatile override var pictureInPictureMode: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                displayPowerMonitor.updatePictureInPictureMode(value)
                vsyncDirty = true
                renderScaleDirty = true
                val _ = framePacing.resetOnLifecycleTransition(resetRenderedTimestamp = true, resetLoadState = false)
            }
        }

    @Volatile override var vsyncMode: VSyncMode = VSyncMode.DEFAULT
        set(value) {
            if (field != value) {
                field = value
                val _ = framePacing.resetOnLifecycleTransition(resetRenderedTimestamp = true, resetLoadState = true)
                vsyncDirty = true
            }
        }

    @Volatile override var frameRateCap: FrameRateCap = FrameRateCap.DEFAULT
        set(value) {
            if (field != value) {
                field = value
                vsyncDirty = true
                val _ = framePacing.resetOnLifecycleTransition(resetRenderedTimestamp = true, resetLoadState = false)
            }
        }

    @Volatile override var governorDegradationPriority: app.linkpoint.core.scene.GovernorDegradationPriority =
        app.linkpoint.core.scene.GovernorDegradationPriority.DEFAULT
        set(value) {
            if (field != value) {
                field = value
                val _ = framePacing.updateDegradationPriority(value)
                forceSync = true
            }
        }

    @Volatile override var hapticsEnabled: Boolean = true

    @Volatile override var predictiveTexturePreloadingEnabled: Boolean = true
        set(value) {
            field = value
            predictivePreloader.enabled = value
            if (!value) {
                predictivePreloadCoordinator.clearAll()
            }
        }

    @Volatile override var auroraSettings: AuroraRenderSettings = AuroraRenderSettings.DEFAULT

    @Volatile override var weatherSettings: WeatherSettings = WeatherSettings.DEFAULT

    @Volatile override var cinematicLook: CinematicLookSettings = CinematicLookSettings.DEFAULT
        set(value) {
            val prev = field
            field = value
            if (prev.isolateSelfOnly != value.isolateSelfOnly) {
                forceSync = true
            }
            if (prev.studioLight != value.studioLight) {
                forceSync = true
            }
        }

    @Volatile override var cinematicLookComparison: CinematicLookComparisonState = CinematicLookComparisonState.DEFAULT

    @Volatile
    override var avatarPoseState: app.linkpoint.core.scene.AvatarPoseState =
        app.linkpoint.core.scene.AvatarPoseState.INACTIVE
        set(value) {
            if (field != value) {
                field = value
                avatarTracker.selfPoserOverrides = AvatarPoser.toQuaternionMap(value)
                avatarTracker.selfPoserPositionOverrides = AvatarPoser.toPositionOffsetMap(value)
            }
        }

    @Volatile
    override var multiAvatarPoseState: app.linkpoint.core.scene.MultiAvatarPoseState =
        app.linkpoint.core.scene.MultiAvatarPoseState.EMPTY
        set(value) {
            if (field != value) {
                val offsetsChanged = field.spatialOffsets != value.spatialOffsets
                field = value
                avatarTracker.avatarPoserOverrides = value.toQuaternionOverrideMap()
                avatarTracker.avatarPoserPositionOverrides = value.toPositionOverrideMap()
                avatarTracker.avatarSpatialOffsets = value.toSpatialOffsetMap()
                if (offsetsChanged) forceSync = true
            }
        }

    @Volatile
    override var selfLiveFaceOverrides: app.linkpoint.core.scene.LiveFacialOverride =
        app.linkpoint.core.scene.LiveFacialOverride.EMPTY
        set(value) {
            if (freezeFrameEnabled) return
            if (field != value) {
                field = value
                avatarTracker.selfLiveFaceOverrides = value
            }
        }

    @Volatile
    override var voiceLipSyncOverrides: Map<UUID, app.linkpoint.core.scene.LiveFacialOverride> = emptyMap()
        set(value) {
            if (freezeFrameEnabled) return
            if (field != value) {
                field = value
                avatarTracker.voiceLipSyncOverrides = value
            }
        }

    override fun resetAvatarSkeleton(ownAvatarId: UUID?) {
        avatarPoseState = app.linkpoint.core.scene.AvatarPoseState.INACTIVE
        multiAvatarPoseState = if (ownAvatarId == null) {
            app.linkpoint.core.scene.MultiAvatarPoseState.EMPTY
        } else {
            multiAvatarPoseState.copy(
                poses = multiAvatarPoseState.poses - ownAvatarId - AvatarPoser.LOCAL_SELF_PLACEHOLDER_ID,
                spatialOffsets = multiAvatarPoseState.spatialOffsets - ownAvatarId - AvatarPoser.LOCAL_SELF_PLACEHOLDER_ID,
            )
        }
        avatarTracker.requestSelfSkeletonReset(ownAvatarId)
        forceSync = true
    }

    @Volatile override var latestWeatherFrame: WeatherFrame = WeatherFrame.CLEAR
        internal set

    @Volatile override var activeBeacon: WorldBeacon? = null

    @Volatile override var cubemapPoseOverride: CameraPose? = null
        set(value) {
            if (field != value) {
                field = value
                if (cubemapCapture.onPoseOverrideChanged(value)) {
                    forceSync = true
                    framePacing.resetPresentedTimestamp()
                }
            }
        }

    override suspend fun awaitCubemapFaceReady(timeoutMs: Long): Boolean = cubemapCapture.awaitFaceReady(timeoutMs)

    @Volatile override var onCameraPoseUpdated: ((pose: CameraPose) -> Unit)? = null

    @Volatile override var onSpatialPoseUpdated: ((pose: CameraPose, avatarPos: Vec3) -> Unit)? = null

    @Volatile override var renderDebugFilter: RenderDebugFilter = RenderDebugFilter()
        set(value) {
            if (field != value) {
                field = value
                val labels: app.linkpoint.viewer.world.shared.SharedProjectedWorldLabelCoordinator? = projectedLabels
                labels?.renderMetadataMask = value.effectiveRenderMetadataMask
                labels?.renderMetadataRangeMeters = value.renderMetadataRangeMeters
                renderScaleDirty = true
            }
        }

    @Volatile override var selectedLocalIds: Set<Long> = emptySet()
        set(value) {
            if (field != value) {
                field = if (value.isEmpty()) emptySet() else HashSet(value)
                bgPrepWorker.invalidate()
                forceSync = true
            }
        }

    @Volatile override var parcelHighlightedLocalIds: Set<Long> = emptySet()
        set(value) {
            if (field != value) {
                field = if (value.isEmpty()) emptySet() else HashSet(value)
                forceSync = true
            }
        }

    @Volatile internal var lastSelfAvatarLocalId: Long? = null

    override fun residentBytesForTexture(id: UUID): Long? = textures?.residentBytesForTexture(id)

    override fun textureConsoleSnapshot(maxEntries: Int): TextureConsoleSnapshot = app.linkpoint.viewer.world.shared.buildTextureConsoleSnapshot(
        residentSnapshots = textures?.coordinator?.residentTextureSnapshots().orEmpty(),
        streamTracks = sharedPool.textureStreamer.streamTrackSnapshots(),
        maxEntries = maxEntries,
    )

    @Volatile override var stats: WorldStats = WorldStats(engineLabel = "GLES 3.0")
        internal set

    // ---- Lifecycle & timing ----
    internal val displayPowerMonitor = DevicePowerDisplayMonitor(context)
    internal val performanceHintController = RenderPerformanceHintController.create(context)
    internal val frameTelemetry = FramePacingTelemetry(
        gpuDurationSource = FramePerformanceTelemetry.GPU_SOURCE_GLES_EXT_TIMER_QUERY_GPU_ELAPSED,
        drawTelemetryScope = FramePerformanceTelemetry.DRAW_SCOPE_CULLED_EXACT,
    )
    internal val frameMetricsBridge = WindowFrameMetricsBridge(frameTelemetry) { currentVSyncDecision.targetFps }
    internal val pssSampler = ThrottledPssSampler(frameTelemetry)
    internal val gpuTimerRing = GlesGpuTimerRing()
    internal val drainedGpuDurationsScratch = LongArray(GlesGpuTimerRing.DEFAULT_MAX_SLOTS)
    internal var frameSyncPhaseNs: Long = 0L
    internal var frameAvatarSkinPhaseNs: Long = 0L
    internal var frameUiPhaseNs: Long = 0L
    internal val frameCounters = GlesFrameCounters()
    internal val offscreenFrameCounters = GlesFrameCounters()
    internal val lastPostPassTelemetry = GlesPostPassTelemetrySnapshot()
    internal val skipFrameStats = GlesSkipFrameStatsTracker()
    internal val gpuMemoryBreakdown = app.linkpoint.viewer.world.shared.GpuMemoryBreakdown()
    internal val ownedDrawnGeometryTracker = GlesOwnedGeometryTracker()
    internal var lastReconciledWireframeBytesRevision: Long = 0L
    internal var godRaysExecutedThisFrame: Boolean = false
    internal var refractionCapturedThisFrame: Boolean = false

    internal val currentVSyncDecision: VSyncDecision get() = framePacing.currentVSyncDecision
    internal val currentBudget: AdaptiveFrameGovernor.BudgetSnapshot get() = framePacing.currentBudget
    internal val appliedThermalTier: ThermalHeadroomTier get() = framePacing.appliedThermalTier
    internal val isThermalThrottling: Boolean get() = appliedThermalTier != ThermalHeadroomTier.NORMAL
    internal val effectiveThermalThrottling: Boolean
        get() = isThermalThrottling || displayPowerMonitor.telemetry.value.powerState.thermalThrottling
    internal val effectiveBatterySaver: Boolean get() = framePacing.effectiveBatterySaver

    internal fun isEffectiveStereoPreviewActive(width: Int = viewportWidth): Boolean = shouldAllowStereoPreviewForRenderer(
        stereoPreviewEnabled = stereoPreviewEnabled,
        viewportWidth = width,
        deviceTier = deviceTier,
        effectiveBatterySaver = effectiveBatterySaver,
        appliedThermalTier = appliedThermalTier,
        powerStateThermalThrottling = displayPowerMonitor.telemetry.value.powerState.thermalThrottling,
        budgetTier = currentBudget.tier,
    )
    internal val surfaceFrameRateApplier = SharedSurfaceFrameRateApplier()
    internal val presentationPacing = GlesPresentationPacingPolicy()

    internal var glInitialized = false
    internal val surfaceScaleState = GlesSurfaceScaleState()
    internal var aspect = 1f

    internal var lastAvatarEyeHeight: Float = AvatarRig.eyeOffsetZ(AvatarRig.REST_HEIGHT)
    internal val viewCamPos = FloatArray(3)

    @Volatile internal var frustumCuller: FrustumCuller? = null
    internal val categoryBeaconCollector = CategoryBeaconCollector()
    internal var lastStructuralVersion = -1L
    internal var lastJellyDollStateVersion = -1L
    internal var lastSyncedMeshDecodeVersion = -1L
    internal var lastSyncedMaterialCompletionVersion = -1L
    internal var lastSyncedLegacyMaterialCompletionVersion = -1L
    internal var lastSyncedMouselook: Boolean = false
    internal var rlvaMaxAvatarDistanceMeters: Float? = null
    internal var rlvaCameraTextureOverride: app.linkpoint.core.tools.RlvaCameraTextureOverride? = null
    internal var rlvaVisualEpoch: Long = 0L

    internal fun reflectionCacheVersion(): Long = combineGlesReflectionCacheVersion(
        structuralVersion = session.scene.structuralVersion,
        rlvaVisualEpoch = rlvaVisualEpoch,
    )

    internal fun invalidateReflectionCachesForRlvaEpochChange() {
        localProbeCapturePass?.invalidateCachedProbes()
        activeLocalProbeTexId = 0
        activeLocalProbeUniforms = null
        localProbeCrossFade.reset()
        planarMirrorPass?.invalidateCachedReflection()
        waterReflectionPass?.invalidateCachedReflection()
    }
    internal var lastSyncNanos = 0L
    internal var lastEnvSyncNanos = 0L
    internal var lastInteriorSyncNanos = 0L
    internal val bounceLight = BounceLight()
    internal val adaptiveExposure = AdaptiveExposure()
    internal var adaptiveExposureEv: Float = 0f
    internal var lastSyncedBounceLightLevel: Int = -1
    internal var lastWeatherShelterCheckNs = 0L
    internal var cachedWeatherSheltered = false
    internal val baseSunLightColor = floatArrayOf(1.0f, 0.95f, 0.85f)
    internal val modulatedSunLightColor = floatArrayOf(1.0f, 0.95f, 0.85f)
    internal var lastAppliedMaxBonesSupported: Int = -1
    internal var lastFrameNanos = 0L
    internal var lastBackgroundWarmupNanos = 0L

    @Volatile
    override var freezeFrameEnabled: Boolean = false
    internal val freezeFrameClock = FreezeFrameClock()
    internal var lastSimFrameNanos: Long = 0L
    internal var currentAnimNowNanos: Long = 0L
    internal val elapsedSeconds: Float
        get() = freezeFrameClock.elapsedSeconds
    internal var frames = 0
    internal var fpsClock = 0L

    // Scratch matrices & draw-list buffers (zero allocations per frame)
    internal val viewMat = FloatArray(16)
    internal val projMat = FloatArray(16)
    internal val viewProjMat = FloatArray(16)
    internal val skyViewMat = FloatArray(16)
    internal val skyViewProjMat = FloatArray(16)
    internal val uvAnimScratch = FloatArray(DRAW_UV_SCRATCH_SIZE)
    internal val silhouetteUniformScratch = FloatArray(3)
    internal val scratchDrawItems = ArrayList<GlesDrawItem<GlesMeshBuffer>>(256)
    internal val scratchObjectDrawItems = ArrayList<GlesDrawItem<GlesMeshBuffer>>(16)
    internal val scratchBatchReplacedKeys = HashSet<app.linkpoint.viewer.world.shared.RegionObjectKey>()
    internal val scratchBatchDrawItems = ArrayList<GlesDrawItem<GlesMeshBuffer>>(64)
    internal val scratchExtraAttachmentKeys = ArrayList<app.linkpoint.viewer.world.shared.RegionObjectKey>(8)
    internal val scratchAffectedObjectIds = HashSet<app.linkpoint.viewer.world.shared.RegionObjectKey>()
    internal val scratchRevealAvatarIds = ArrayList<Long>()
    internal val pendingTextureIndex = GlesPendingTextureIndex()
    internal val retainedDrawCache = RetainedGlesDrawCache<GlesMeshBuffer>()
    internal var lastHighlightTransparent = false
    internal var lastSecondaryMapsAllowed = true
    internal var lastAvatarSecondaryMapsAllowed = true
    internal var lastPbrMaterialsEnabled = true
    internal var lastAvatarPbrMaterialsMode: AvatarPbrMaterialsMode = AvatarPbrMaterialsMode.DEFAULT
    internal var lastPbrAutoDisabledForVulkan: Boolean = false
    internal var lastRetainMouselookHeadForReflections: Boolean = false
    internal var lastGlesRefractionMapsAllowed: Boolean = false
    internal var sunShadowSceneMotionDirty = false
    internal var projectorShadowSceneMotionDirty = false
    internal val markSunShadowSceneMotionDirty: () -> Unit = {
        sunShadowSceneMotionDirty = true
        projectorShadowSceneMotionDirty = true
    }
    internal var isBuildingDrawItems: Boolean = false
    internal var isRebuildingObjectDrawItems: Boolean = false
    internal var textureDestroyEpoch: Long = 0L

    @Volatile internal var hasPendingDrawTextures: Boolean = true
    internal var hasPendingMaterialsInBuild: Boolean = false
    internal var lastMaterialCompletionVersion: Long = -1L
    internal var lastLegacyMaterialCompletionVersion: Long = -1L
    internal var lastBomMaterialVersion: Long = -1L
    internal var lastSplitSpecularReadyGeneration: Long = -1L
    internal var lastSplitTransmissionThicknessReadyGeneration: Long = -1L
    internal var lastSplitClearcoatReadyGeneration: Long = -1L
    internal var lastSplitSheenReadyGeneration: Long = -1L
    internal var lastDiffuseTransmissionReadyGeneration: Long = -1L
    internal val renderScaleController = GlesRenderScaleController()

    @Volatile internal var renderScaleDirty = true

    @Volatile internal var appliedRenderScale = 1.0f

    @Volatile internal var appliedDynamicResolutionActive = false

    internal fun effectiveDrawDistanceMeters(): Float = WorldRenderOptimization.resolveEffectiveDrawDistanceMeters(
        userDrawDistanceMeters = drawDistanceMeters,
        drawDistanceScale = currentBudget.drawDistanceScale,
        deviceTier = deviceTier,
    )

    override fun effectiveLodFactor(): Float = effectiveWorldLodFactor(lodFactor, currentBudget.lodScaleMultiplier, deviceTier)

    internal fun resolveAvatarSkinDistances(
        maxAvatarDistanceMeters: Float? = null,
        avatarDrawDistanceMeters: Float? = resolveAvatarQualityPolicy().effectiveAvatarDrawDistanceMeters,
        degradationPriority: GovernorDegradationPriority = currentBudget.degradationPriority,
    ): WorldRenderOptimization.AvatarSkinDistances = GlesDynamicGeometryStepper.resolveAvatarSkinDistances(
        deviceTier = deviceTier,
        budgetTier = currentBudget.tier,
        batterySaverEnabled = effectiveBatterySaver,
        drawDistanceMeters = WorldRenderOptimization.resolveFrustumFarDistanceMeters(
            effectiveWorldDrawDistanceMeters = effectiveDrawDistanceMeters(),
            effectiveAvatarDrawDistanceMeters = avatarDrawDistanceMeters,
        ),
        degradationPriority = degradationPriority,
    ).clampedToMaxDistance(maxAvatarDistanceMeters)

    internal fun effectiveMaxDrawnObjects(): Int = WorldRenderOptimization.resolveEffectiveMaxDrawnObjects(
        userMaxDrawnObjects = maxDrawnObjects,
        drawnObjectsScale = currentBudget.drawnObjectsScale,
        deviceTier = deviceTier,
    )

    internal fun effectiveMaxAvatarComplexity(): Int = WorldRenderOptimization.resolveEffectiveMaxAvatarComplexity(
        userMaxAvatarComplexity = avatarTracker.maxAvatarComplexity,
        avatarComplexityScale = currentBudget.avatarComplexityScale,
        deviceTier = deviceTier,
    )

    internal fun effectiveTerrainMaxTextureDimension(
        caps: GlesSoftwareRendererCapabilities = softwareRendererCaps,
    ): Int = minOf(
        caps.maxTerrainArrayDimension.coerceAtLeast(1),
        textureFetcher.maxDimension.coerceAtLeast(1),
    )

    internal fun appliedRenderScalePercent(): Int = (appliedRenderScale * 100f).roundToInt().coerceIn(50, 100)

    internal val bgPrepWorker = BackgroundFramePrepWorker(
        threadName = "linkpoint-gles-frame-prep",
        tidProvider = { Process.myTid() },
        onWorkerThreadStarted = { tid -> performanceHintController.registerWorkerThread(tid) },
    )
    internal val scratchLifecycleCoordinator = RendererScratchLifecycleCoordinator().apply {
        register(
            onMemoryTrim = { tier ->
                if (tier.isAggressive) {
                    cpuSkinScratch.clear()
                }
            },
            onRegionChange = {
                cpuSkinScratch.clear()
            },
            onDestroy = {
                cpuSkinScratch.clear()
            },
        )
        register(
            onMemoryTrim = {
                reflectionCulling.reset()
            },
            onRegionChange = {
                reflectionCulling.reset()
                offscreenPassCoordinator.reset()
            },
            onDestroy = {
                reflectionCulling.reset()
                offscreenPassCoordinator.reset()
            },
        )
        register(
            onMemoryTrim = {
                bgPrepWorker.invalidate()
            },
            onRegionChange = {
                bgPrepWorker.invalidate()
            },
            onDestroy = {
                bgPrepWorker.shutdown()
            },
        )
    }
    internal val predictivePreloadCoordinator =
        SharedPredictivePreloadCoordinator(
            bgPrepWorker,
            predictivePreloader,
            session.scene,
            { session.selfId },
            sharedPool,
            textureFetcher,
            peekMaterial = { id -> materialFetcher?.peek(id) },
            maxWarmQueueSize = MAX_PREDICTIVE_WARM_QUEUE,
        )
    internal val lightPosRangeBuf = FloatArray(GlesShaderCatalog.MAX_POINT_LIGHTS_ES3 * 4)
    internal val lightColorIntBuf = FloatArray(GlesShaderCatalog.MAX_POINT_LIGHTS_ES3 * 4)
    internal val colorUniformBuf = FloatArray(4)
    internal val emissiveUniformBuf = FloatArray(3)
    internal val bucketBoundTextures = IntArray(11) { -1 }

    internal val sharedTexturePooledListener: (UUID, app.linkpoint.viewer.world.shared.SharedTextureEntry) -> Unit = {
            id,
            _,
        ->
        if (!destroyed && sharedPool.textureStreamer.isVisibleTrack(id)) {
            hasPendingDrawTextures = true
            retainedDrawCache.invalidate()
        }
    }

    internal override fun isEffectiveThermalThrottlingActive(): Boolean = effectiveThermalThrottling

    protected override fun resolveEffectiveStereoPreviewActive(): Boolean = isEffectiveStereoPreviewActive()

    protected override fun avatarPoseFor(localId: Long): AvatarPose? = avatarTracker.poseFor(localId)

    protected override fun animeshPoseFor(localId: Long): AvatarPose? = avatarTracker.animeshPoseFor(localId)

    protected override fun gizmoOwnLocalId(): Long? = lastSelfAvatarLocalId

    protected override fun pickHudAt(
        x: Float,
        y: Float,
        viewWidth: Int,
        viewHeight: Int,
    ): app.linkpoint.viewer.world.HudPickHit? = hudPass?.pickAt(effectiveVisibleHudIds, ::hudTransformFor, x, y, viewWidth, viewHeight)

    protected override fun pickSpecificHud(
        hudRootId: Long,
        x: Float,
        y: Float,
        viewWidth: Int,
        viewHeight: Int,
        targetLocalId: Long?,
    ): app.linkpoint.viewer.world.HudPickHit? = hudPass?.pickHud(hudRootId, hudTransformFor(hudRootId), x, y, viewWidth, viewHeight, targetLocalId)

    protected override fun tapHud(
        x: Float,
        y: Float,
        viewWidth: Int,
        viewHeight: Int,
    ): app.linkpoint.viewer.world.shared.HudTapOutcome = hudPass?.onTap(effectiveVisibleHudIds, ::hudTransformFor, x, y, viewWidth, viewHeight)
        ?: app.linkpoint.viewer.world.shared.HudTapOutcome.MISS

    protected override fun activateVirtualHudPrim(
        localId: Long,
        centerX: Float,
        centerY: Float,
        viewWidth: Int,
        viewHeight: Int,
    ): Boolean = hudPass?.activateVirtualPrim(effectiveVisibleHudIds, ::hudTransformFor, localId, centerX, centerY, viewWidth, viewHeight) == true

    protected override fun buildDiagnosticRayTargets(
        pose: CameraPose,
        fovDegrees: Float,
    ): List<app.linkpoint.viewer.world.shared.SharedPendingRayTarget> = GlesSceneDiagnostics.buildDiagnosticRayTargets(
        session = session,
        drawn = drawn,
        pose = pose,
        fov = fovDegrees,
        culler = frustumCuller,
        selfLocalId = ownLocalId,
        lodFactor = lodFactor,
        textures = textures,
        textureFetcher = textureFetcher,
        waterHiddenLocalIds = waterHiddenLocalIds,
        meshes = meshes,
        sculpts = sculpts,
    )

    protected override fun applyAvatarComplexitySettings(
        maxArc: Int,
        overrides: Map<UUID, AvatarRenderOverride>,
        alwaysShowFriends: Boolean,
        friendIds: Set<UUID>,
    ) {
        avatarTracker.maxAvatarComplexity = maxArc
        avatarTracker.avatarOverrides = overrides
        avatarTracker.alwaysShowFriends = alwaysShowFriends
        avatarTracker.friendAvatarIds = friendIds
    }

    protected override fun computeEffectiveMaxAvatarComplexity(): Int = effectiveMaxAvatarComplexity()

    protected override fun setBackendGriefGuard(coordinator: GriefGuardCoordinator?) {
        avatarTracker.griefGuard = coordinator
    }

    protected override fun setBackendForceJellyDollNonSelf(force: Boolean) {
        avatarTracker.forceJellyDollNonSelf = force
    }

    protected override fun backendAvatarComplexityOf(avatarId: UUID): AvatarComplexityReport? = avatarTracker.complexityReportFor(avatarId)

    protected override var backendOnSelfComplexityUpdated: ((AvatarComplexityReport?) -> Unit)?
        get() = avatarTracker.onSelfComplexityUpdated
        set(value) {
            avatarTracker.onSelfComplexityUpdated = value
        }

    protected override fun backendSelfComplexityReport(): AvatarComplexityReport? = avatarTracker.selfComplexityReport()

    protected override var backendOnNearbyComplexityUpdated: ((Map<UUID, AvatarComplexityReport>) -> Unit)?
        get() = avatarTracker.onNearbyComplexityUpdated
        set(value) {
            avatarTracker.onNearbyComplexityUpdated = value
        }

    protected override fun backendNearbyComplexityReports(): Map<UUID, AvatarComplexityReport> = avatarTracker.nearbyComplexityReports()

    protected override fun drawnFaceCount(localId: Long): Int? = drawn[localId]?.faces?.let { LlMesh.faceSlotCountOf(it) { face -> face.faceIndex } }

    protected override fun isDrawnRiggedAttachment(localId: Long): Boolean = drawn[localId]?.isRiggedAttachment == true

    override fun updateRenderDebugFilter(transform: (RenderDebugFilter) -> RenderDebugFilter) {
        val prevHighlight = renderDebugFilter.highlightTransparent
        val prevMouselookVis = renderDebugFilter.mouselookSelfVisibility
        val prevWireframe = renderDebugFilter.showWireframe
        val next = transform(renderDebugFilter)
        renderDebugFilter = next
        if (prevHighlight != next.highlightTransparent ||
            prevMouselookVis != next.mouselookSelfVisibility ||
            prevWireframe != next.showWireframe
        ) {
            retainedDrawCache.invalidate()
        }
        if (!prevWireframe && next.showWireframe) {
            pendingWireframeBufferEvict = false
            pendingWireframeCacheRefresh = true
        } else if (prevWireframe && !next.showWireframe) {
            pendingWireframeCacheRefresh = false
            pendingWireframeBufferEvict = true
        }
        forceSync = true
    }

    override fun resetRenderDebugFilter(preserveMouselookPref: Boolean) {
        val prevHighlight = renderDebugFilter.highlightTransparent
        val prevMouselookVis = renderDebugFilter.mouselookSelfVisibility
        val prevWireframe = renderDebugFilter.showWireframe
        val keepMouselook = if (preserveMouselookPref) {
            renderDebugFilter.mouselookSelfVisibility
        } else {
            MouselookSelfVisibility.HIDE_ALL
        }
        val keepFriendsOnly = if (preserveMouselookPref) renderDebugFilter.renderFriendsOnly else false
        renderDebugFilter = RenderDebugFilter(
            mouselookSelfVisibility = keepMouselook,
            renderFriendsOnly = keepFriendsOnly,
        )
        if (prevHighlight || prevMouselookVis != keepMouselook || prevWireframe) {
            retainedDrawCache.invalidate()
        }
        if (prevWireframe) {
            pendingWireframeCacheRefresh = false
            pendingWireframeBufferEvict = true
        }
        forceSync = true
    }

    override fun currentEyePosition(): Vec3 = lastCameraPose.eye

    override fun pickTerrainAtScreen(xPx: Float, yPx: Float): Vec3? = viewportPicker.pickTerrainAtScreen(xPx, yPx, viewportWidth, viewportHeight)

    override fun pickCenter(): PickHit? = viewportPicker.pickCenter(viewportWidth, viewportHeight, aspect)

    override fun pickDiagnosticCenter(): Boolean = viewportPicker.pickDiagnosticCenter(attachedSurface)

    override fun captureSceneDiagnostics(
        includeMeshIntegrityCheck: Boolean,
        includeAllRegionObjects: Boolean,
    ): SceneDiagnosticsSnapshot = MainThreadMarshal.runOnMainThreadBounded(
        mainHandler = mainHandler,
        operationName = "GlesWorldRenderer.captureSceneDiagnostics",
    ) {
        val env = envPasses
        val pacingSnapshot = frameTelemetry.snapshot()
        GlesSceneDiagnostics.captureSnapshot(
            session = session,
            drawn = drawn,
            avatarTracker = avatarTracker,
            pose = lastCameraPose,
            cameraModeLabel = cameraRig.mode.label,
            fov = fovDegrees,
            drawDist = drawDistanceMeters,
            filter = renderDebugFilter,
            culler = frustumCuller,
            selfLocalId = ownLocalId,
            lodFactor = lodFactor,
            textures = textures,
            textureFetcher = textureFetcher,
            waterHiddenLocalIds = waterHiddenLocalIds,
            meshes = meshes,
            sculpts = sculpts,
            particlesCount = stats.particles,
            lightsCount = activeLights.size,
            skyEnabled = renderDebugFilter.showSky,
            cloudsActive = env?.isCloudsActive == true,
            starsActive = env?.isStarsActive == true,
            terrainActive = renderDebugFilter.showTerrain && env?.isTerrainReady == true,
            waterActive = renderDebugFilter.showWater,
            materialStatuses = shaders?.compileRecords().orEmpty(),
            includeMeshIntegrityCheck = includeMeshIntegrityCheck,
            includeAllRegionObjects = includeAllRegionObjects,
            pipelineTelemetry = lastPostPassTelemetry.toRenderPipelineTelemetry(
                isEs3 = glContext.isEs3,
                dynamicResolutionEnabled = appliedDynamicResolutionActive,
                maxRenderScalePercent = appliedRenderScalePercent(),
                auroraSkyActive =
                renderDebugFilter.showSky && renderDebugFilter.showSkyAurora && auroraSettings.skyAuroraEnabled,
                shaderVariantsWarmed = shaders?.warmedVariantCount ?: 0,
                shaderVariantsScheduled = shaders?.scheduledWarmupCount ?: 0,
                skipFrameIdleCount = skipFrameStats.idleCount,
                skipFrameSpuriousCount = skipFrameStats.spuriousCount,
                skipFrameDisplayStuffedCount = skipFrameStats.displayStuffedCount,
                skipFrameReclaimMemoryCount = skipFrameStats.reclaimMemoryCount,
                pboStagingBytes = textures?.pboRingBytes ?: 0L,
                pboUploadCount = textures?.pboUploadCount ?: 0L,
                pboCpuFallbackCount = textures?.pboCpuFallbackCount ?: 0L,
            ),
            frameTelemetry = frameTelemetry.toDiagnosticsTelemetry(
                fps = stats.fps,
                targetFps = stats.targetFps,
                meanFrameMs = stats.frameTimeMs,
                snapshot = pacingSnapshot,
            ),
            uiFrameTelemetry = frameTelemetry.toUiDiagnosticsTelemetry(
                snapshot = pacingSnapshot,
            ),
            materialFetcher = materialFetcher,
            sharedPool = sharedPool,
            thermalGovernor = framePacing.buildThermalGovernorTelemetry(
                displayPowerMonitor.telemetry.value.powerState,
            ),
        )
    }

    @androidx.annotation.VisibleForTesting
    fun setThermalOverrideForTesting(override: DevicePowerDisplayMonitor.ThermalSensorOverride?) {
        displayPowerMonitor.setThermalOverrideForTesting(override)
        vsyncDirty = true
    }

    override fun attach(sv: WorldSurfaceView) {
        SurfaceCallbackPolicy.attach(
            previousSurface = attachedSurface,
            newSurface = sv,
            holderOf = { it.holder },
            removeCallback = { it.removeCallback(this) },
            addCallback = { it.addCallback(this) },
            onReplaceSurface = {
                frameMetricsBridge.detach()
                surfaceFrameRateApplier.reset()
                surfaceScaleState.reset()
                val _ = framePacing.resetOnLifecycleTransition(resetRenderedTimestamp = true, resetLoadState = true)
                glContext.detachWindowSurface()
            },
            onAttachSurface = { surfaceView ->
                attachedSurface = surfaceView
                displayPowerMonitor.updateDisplay(surfaceView.display)
                if (started) {
                    frameMetricsBridge.attach(surfaceView)
                }
                vsyncDirty = true
            },
        )
        attachViewportSurfaceListeners(sv, context)
    }

    override fun stop() {
        cubemapCapture.onLifecycleStoppedOrDestroyed()
        activeTouchController?.dispatchCancel()
        hudControls.cancelActiveHudGrab()
        worldTouchGrab.cancelActiveGrab()
        started = false
        lastFrameNanos = 0L
        clearRetainedDrawCacheAndScratch()
        gpuTimerRing.releaseQueries(
            contextValid = glContext.isInitialized && (glContext.makeCurrentOffscreen() || glContext.makeCurrentWindow()),
        )
        val _ = framePacing.resetOnLifecycleTransition(resetRenderedTimestamp = true, resetLoadState = true)
        presentationPacing.reset()
        projectedLabels.reset()
        gizmoController.reset()
        frameMetricsBridge.detach()
        pssSampler.stop()
        displayPowerMonitor.stop()
        Choreographer.getInstance().removeFrameCallback(this)
        trimDispatcher.onStopped()
    }

    internal fun shouldAllowEs2WindowMsaa(): Boolean = GlesAntiAliasingPolicy.shouldAllowEs2WindowMsaa(
        requestedMode = antiAliasingMode,
        deviceTier = deviceTier,
        batterySaverEnabled = SharedFramePacingCoordinator.resolveEffectiveBatterySaver(
            batterySaverEnabled = batterySaverEnabled,
            telemetry = displayPowerMonitor.telemetry.value,
        ),
        thermalThrottling = effectiveThermalThrottling,
        conserveBudget = currentBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE,
    )

    override fun surfaceCreated(holder: SurfaceHolder) {
        if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, attachedSurface?.holder)) return
        if (reconcileEs2WindowMsaaIfNeeded(recoverySurface = holder.surface, forceCheck = true)) {
            return
        }
        when (glContext.attachWindowSurfaceStatus(holder.surface, allowEs2WindowMsaa = shouldAllowEs2WindowMsaa())) {
            GlesEglStatus.OK -> {
                ensureGlInitialized()
                surfaceFrameRateApplier.reset()
                presentationPacing.reset()
                vsyncDirty = true
            }

            GlesEglStatus.CONTEXT_LOST -> {
                handleContextLost(holder.surface)
            }

            GlesEglStatus.SURFACE_ERROR, GlesEglStatus.NOT_READY -> return
        }
    }

    override fun surfaceChanged(
        holder: SurfaceHolder,
        format: Int,
        width: Int,
        height: Int,
    ) {
        if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, attachedSurface?.holder)) return
        surfaceScaleState.onSurfaceChanged(
            width = width,
            height = height,
            layoutWidth = attachedSurface?.width ?: 0,
            layoutHeight = attachedSurface?.height ?: 0,
        )
        applySurfaceScaleIfNeeded(holder)
        viewportWidth = width.coerceAtLeast(1)
        viewportHeight = height.coerceAtLeast(1)
        aspect = viewportWidth.toFloat() / viewportHeight.toFloat()
        hudPass?.setViewport(viewportWidth, viewportHeight)
        displayPowerMonitor.updateDisplay(attachedSurface?.display)
        vsyncDirty = true
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, attachedSurface?.holder)) return
        activeTouchController?.dispatchCancel()
        worldTouchGrab.cancelActiveGrab()
        surfaceScaleState.reset()
        surfaceFrameRateApplier.reset()
        presentationPacing.reset()
        val _ = framePacing.resetOnLifecycleTransition(resetRenderedTimestamp = false, resetLoadState = true)
        gpuTimerRing.releaseQueries(
            contextValid = glContext.isInitialized && (glContext.makeCurrentOffscreen() || glContext.makeCurrentWindow()),
        )
        // Keep EGLContext + shaders + VBOs + GL textures alive on the 1x1 pbuffer so
        // switching tabs (background retention) resumes instantaneously without rebuilding.
        glContext.detachWindowSurface()
    }

    /**
     * Recover from `EGL_CONTEXT_LOST`: drop all stale GL object handles without issuing `glDelete*`
     * calls against the invalidated context, tear down and recreate the EGL context, re-attach the
     * live [Surface] if valid, and re-initialize GL resources.
     */
    internal fun handleContextLost() {
        handleContextLost(attachedSurface?.holder?.surface)
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!started || destroyed) return
        try {
            executeDoFrame(frameTimeNanos)
        } finally {
            // Schedule the next VSYNC callback after the current frame finishes so slow software
            // GLES frames (SwiftShader) always yield to queued main-thread Handler messages
            // (UI input, thermal overrides, diagnostics, teardown) instead of starving the Looper.
            if (started && !destroyed) {
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
    }

    internal fun publishFrameTelemetryStats(
        frameCount: Int,
        avgFrameMs: Float,
        nowNanos: Long,
        effectiveBatterySaver: Boolean = batterySaverEnabled,
        vsyncStatus: String = currentVSyncDecision.statusBadge,
        targetFps: Int = currentVSyncDecision.targetFps.roundToInt(),
        tex: GlesTextureCache? = textures,
    ) {
        val memBreakdown = computeGpuMemoryBreakdown()
        stats = buildGles1HzWorldStats(
            currentStats = stats,
            frameCount = frameCount,
            avgFrameMs = avgFrameMs,
            nowNanos = nowNanos,
            engineLabel = glContext.engineLabel,
            effectiveBatterySaver = effectiveBatterySaver,
            maxRenderScalePercent = appliedRenderScalePercent(),
            vsyncStatus = vsyncStatus,
            targetFps = targetFps,
            frameTelemetry = frameTelemetry,
            framePacing = framePacing,
            powerState = displayPowerMonitor.telemetry.value.powerState,
            session = session,
            textureFetcher = textureFetcher,
            previewMipCount = tex?.previewMipCount ?: 0,
            upgradedOnGpuCount = tex?.upgradedOnGpuCount ?: 0,
            texBytesUsed = memBreakdown.textureBytes,
            gpuMemoryBreakdown = memBreakdown,
            gpuTextureEvictions = tex?.gpuTextureEvictions ?: 0L,
            gpuTextureEvictedBytes = tex?.gpuTextureEvictedBytes ?: 0L,
            skipFrameIdleCount = skipFrameStats.idleCount,
            skipFrameSpuriousCount = skipFrameStats.spuriousCount,
            skipFrameDisplayStuffedCount = skipFrameStats.displayStuffedCount,
            skipFrameReclaimMemoryCount = skipFrameStats.reclaimMemoryCount,
            pboStagingBytes = tex?.pboRingBytes ?: 0L,
            pboUploadCount = tex?.pboUploadCount ?: 0L,
            pboCpuFallbackCount = tex?.pboCpuFallbackCount ?: 0L,
        )
    }

    /**
     * Pure-Kotlin dynamic-geometry stepper backing [stepDynamicGeometry]: iterates only tracked
     * [animatedDrawnIds] and [flexDrawnIds] instead of scanning every entry in [drawn], and
     * returns `true` only when [RetainedGlesDrawCache] must be invalidated (JellyDoll state
     * transition or newly allocated/resized bone scratch arrays).
     */
    internal object GlesDynamicGeometryStepper {
        fun interface FlexiVertexUploader {
            fun upload(
                buffer: GlesMeshBuffer,
                vertexCount: Int,
                positions: FloatArray,
                normals: FloatArray,
                uvs: FloatArray,
                boundsMinMax: FloatArray,
                indices: IntArray?,
                tangentsScratch: FloatArray?,
                bitangentsScratch: FloatArray?,
            )
        }

        /** Match Filament `WorldRenderer.AVATAR_SKIN_DISTANCE` / `AVATAR_GPU_SKIN_DISTANCE`. */
        const val AVATAR_SKIN_DISTANCE = 48f
        const val AVATAR_GPU_SKIN_DISTANCE = 96f

        fun resolveAvatarSkinDistances(
            deviceTier: DeviceTier = DeviceTier.STANDARD,
            budgetTier: AdaptiveFrameGovernor.BudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            batterySaverEnabled: Boolean = false,
            drawDistanceMeters: Float = WorldRenderOptimization.DEFAULT_DRAW_DISTANCE_METERS,
            degradationPriority: GovernorDegradationPriority = GovernorDegradationPriority.BALANCED,
        ): WorldRenderOptimization.AvatarSkinDistances = WorldRenderOptimization.resolveAvatarSkinDistances(
            deviceTier = deviceTier,
            budgetTier = budgetTier,
            batterySaverEnabled = batterySaverEnabled,
            drawDistanceMeters = drawDistanceMeters,
            baseCpuDistanceMeters = AVATAR_SKIN_DISTANCE,
            baseGpuDistanceMeters = AVATAR_GPU_SKIN_DISTANCE,
            degradationPriority = degradationPriority,
        )

        fun step(
            drawn: Map<Long, GlesDrawnObject>,
            animatedDrawnIds: Set<Long>,
            flexDrawnIds: Set<Long>,
            scene: SceneStore,
            avatarTracker: SharedAvatarPoseCoordinator,
            dt: Float,
            nowNanos: Long,
            elapsedSeconds: Float,
            updateObjectTransform: (GlesDrawnObject, SimObject, Vec3, Quat, SimObject?, SimObject?) -> Unit,
            updateRiggedPose: (GlesDrawnObject, LlMesh.MeshSkin, AvatarPose, List<MeshFace?>?) -> Boolean,
            updateStaticVertices: (GlesMeshBuffer, MeshFace) -> Unit,
            camPos: FloatArray? = null,
            maxSkinDistance: Float = AVATAR_SKIN_DISTANCE,
            maxGpuSkinDistance: Float = AVATAR_GPU_SKIN_DISTANCE,
            frustumCuller: FrustumCuller? = null,
            frameIndex: Long = 0L,
            flexiStepDivisor: Int = SharedFlexiblePrimPolicy.FULL_STEP_DIVISOR,
            maxFlexiDistance: Float = SharedFlexiblePrimPolicy.MAX_FLEXI_DISTANCE_METERS,
            maxFlexiUpdatesPerFrame: Int = SharedFlexiblePrimPolicy.UNRESTRICTED_MAX_UPDATES_PER_FRAME,
            flexiScratch: FlexiScratchBuffers? = null,
            updateStaticVerticesRaw: FlexiVertexUploader? = null,
            ownerTransformCache: SharedAvatarPoseCoordinator.OwnerTransformCache? = null,
            onDynamicShadowMotion: (() -> Unit)? = null,
            onTransparentSortDirty: (() -> Unit)? = null,
            windDir: Vec3 = FlexibleParams.DEFAULT_WIND_DIR,
            cpuSkinScratch: MeshSkinner.CpuSkinScratch? = null,
            posedBoundsScratch: FloatArray? = null,
            updateRiggedVertices: ((GlesMeshBuffer, MeshFace, Int) -> Unit)? = null,
            maxAvatarDistanceMeters: Float? = null,
            isolatedLocalId: Long? = null,
        ): Boolean = GlesAvatarSyncCoordinator.stepDynamicGeometry(
            drawn = drawn,
            animatedDrawnIds = animatedDrawnIds,
            flexDrawnIds = flexDrawnIds,
            scene = scene,
            avatarTracker = avatarTracker,
            dt = dt,
            nowNanos = nowNanos,
            elapsedSeconds = elapsedSeconds,
            updateObjectTransform = updateObjectTransform,
            updateRiggedPose = updateRiggedPose,
            updateStaticVertices = updateStaticVertices,
            camPos = camPos,
            maxSkinDistance = maxSkinDistance,
            maxGpuSkinDistance = maxGpuSkinDistance,
            frustumCuller = frustumCuller,
            frameIndex = frameIndex,
            flexiStepDivisor = flexiStepDivisor,
            maxFlexiDistance = maxFlexiDistance,
            maxFlexiUpdatesPerFrame = maxFlexiUpdatesPerFrame,
            flexiScratch = flexiScratch,
            updateStaticVerticesRaw = updateStaticVerticesRaw,
            ownerTransformCache = ownerTransformCache,
            onDynamicShadowMotion = onDynamicShadowMotion,
            onTransparentSortDirty = onTransparentSortDirty,
            windDir = windDir,
            cpuSkinScratch = cpuSkinScratch,
            posedBoundsScratch = posedBoundsScratch,
            updateRiggedVertices = updateRiggedVertices,
            maxAvatarDistanceMeters = maxAvatarDistanceMeters,
            isolatedLocalId = isolatedLocalId,
        )
    }

    internal val particleBatches = ParticleBatchSet()
    internal var cachedMuteEntries: List<app.linkpoint.core.model.MuteEntry>? = null
    internal var cachedMutedParticleIds: Set<UUID> = emptySet()

    internal fun updateWornHuds() = hudControls.updateWornHuds(ownLocalId)

    internal fun isRiggedMeshObject(o: SimObject): Boolean = pickingSupport.isRiggedMeshObject(o)

    internal fun pickTransformForObject(o: SimObject): Pair<Vec3, Quat>? = pickingSupport.pickTransformForObject(o)

    internal fun cpuFacesForPick(
        o: SimObject,
        distance: Float,
    ): List<MeshFace>? = pickingSupport.cpuFacesForPick(o, distance)

    internal fun applySurfaceFrameRate(
        surface: Surface?,
        decision: VSyncDecision,
    ) = surfaceFrameRateApplier.apply(surface, decision)

    internal fun objectSignature(
        o: SimObject,
        lod: String?,
        ownerKey: Long,
        maxBonesSupported: Int = GlesShaderCatalog.MAX_GPU_BONES_ES3,
        attachmentPoint: Int = 0,
        isJellyDolled: Boolean = false,
    ): Int = computeGlesObjectSignature(
        o = o,
        lod = lod,
        ownerKey = ownerKey,
        gpuSkinningEnabled = gpuSkinningEnabled,
        maxBonesSupported = maxBonesSupported,
        attachmentPoint = attachmentPoint,
        animeshRootLocalId = session.scene.animeshRoot(o)?.localId ?: 0L,
        foliageTerrainKey = if (o.isGrass) FoliageMeshGenerator.terrainConformanceKey(o, session.heightmap) else 0L,
        isJellyDolled = isJellyDolled,
    )

    override fun onStartResetBackendPacer() {
        presentationPacing.reset()
    }

    override fun onStartLifecycleMonitoring() {
        frameTelemetry.resetWindow()
        skipFrameStats.reset()
        displayPowerMonitor.start(attachedSurface?.display)
        frameMetricsBridge.attach(attachedSurface)
        pssSampler.start()
    }

    override fun postStartFrameCallback() {
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun isEffectiveStereoPreviewActiveForWidth(width: Int): Boolean = isEffectiveStereoPreviewActive(width)

    override fun backgroundPrepWorker(): app.linkpoint.viewer.world.shared.BackgroundFramePrepWorker = bgPrepWorker

    override fun isAvatarJellyDolled(localId: Long): Boolean = avatarTracker.isJellyDolled(localId)

    override fun collectVirtualAccessibilityNodes(viewWidth: Int, viewHeight: Int): List<VirtualWorldNode> = buildVirtualAccessibilityNodes(viewWidth, viewHeight)

    override fun onDrainPendingTrimWhenStopped() = drainPendingTrimWhenStopped()

    override fun computeResidencyGpuMemoryBreakdown(
        out: app.linkpoint.viewer.world.shared.GpuMemoryBreakdown,
    ): app.linkpoint.viewer.world.shared.GpuMemoryBreakdown = computeGpuMemoryBreakdown(out)

    override fun currentDrawnObjectCount(): Int = drawn.size

    override fun applyResolvedBudgetOnRenderThread(budget: MemoryBudgetProfile) = applyResolvedBudgetOnGlThread(budget)

    internal fun drainPendingDeviceTier() {
        val nextTier = pendingDeviceTier.consume() ?: return
        if (nextTier == deviceTier) return
        val _ = runGlesDeviceTierSwitch(
            nextTier = nextTier,
            glInitialized = glInitialized,
            makeCurrentStatus = {
                if (glContext.hasWindowSurface) {
                    glContext.makeCurrentWindowStatus()
                } else {
                    glContext.makeCurrentOffscreenStatus()
                }
            },
            applyNonGlState = { tier ->
                val previousEffectiveArc = effectiveMaxAvatarComplexity()
                val previousEffectiveDrawDist = effectiveDrawDistanceMeters()
                val previousEffectiveMaxObjects = effectiveMaxDrawnObjects()
                val previousEffectivePbr = effectivePbrMaterialsEnabled()
                deviceTier = tier
                if (glInitialized) {
                    softwareRendererCaps = resolveGlesSoftwareRendererCapabilities(
                        isSoftwareRenderer = softwareRendererCaps.isSoftwareRenderer,
                        maxTextureSize = glContext.maxTextureSize,
                        deviceTier = tier,
                    )
                    _gpuSkinningSupportedState.value = useEs3Pipeline && glContext.supportsHardwareSkinning
                }
                val tierResult = framePacing.updateDeviceTier(tier)
                SharedFramePacingCoordinator.applyWorkerConcurrencyUpdate(
                    dirty = tierResult.workerConcurrencyDirty,
                    maxBackgroundWorkers = tierResult.maxBackgroundWorkers,
                    powerConstrained = tierResult.workerConcurrencyConstrained,
                    sharedPool = sharedPool,
                    textureFetcher = textureFetcher,
                    thermalTier = tierResult.thermalTier,
                    effectiveBatterySaver = tierResult.effectiveBatterySaver,
                )
                var effectiveArcChanged = false
                lastEffectiveMaxAvatarComplexity = WorldRenderOptimization.reconcileEffectiveMaxAvatarComplexity(
                    previousEffectiveCeiling = previousEffectiveArc,
                    userMaxAvatarComplexity = avatarTracker.maxAvatarComplexity,
                    avatarComplexityScale = currentBudget.avatarComplexityScale,
                    deviceTier = tier,
                ) {
                    effectiveArcChanged = true
                }
                if (!currentBudget.predictivePreloadsAllowed) {
                    predictivePreloadCoordinator.clearAll()
                }
                lastResolvedBudget = recomputeMemoryBudgetForDeviceTier(lastResolvedBudget, tier)
                vsyncDirty = true
                es2WindowMsaaReconcileDirty = true
                if (tierResult.renderScaleDirty) {
                    renderScaleDirty = true
                }
                if ((surfaceScaleState.nativeWidth <= 0 || surfaceScaleState.nativeHeight <= 0) &&
                    viewportWidth > 0 &&
                    viewportHeight > 0
                ) {
                    surfaceScaleState.onSurfaceChanged(viewportWidth, viewportHeight)
                }
                applySurfaceScaleIfNeeded(attachedSurface?.holder)
                val effectiveCapsChanged =
                    effectiveDrawDistanceMeters() != previousEffectiveDrawDist ||
                        effectiveMaxDrawnObjects() != previousEffectiveMaxObjects ||
                        effectivePbrMaterialsEnabled() != previousEffectivePbr
                if (tierResult.shadowsDirty || tierResult.postProcessingDirty || tierResult.budgetTierChanged || effectiveArcChanged || effectiveCapsChanged) {
                    forceSync = true
                }
                if (tier == DeviceTier.CONSTRAINED) {
                    retainedDrawCache.clear()
                    pendingTextureIndex.clear()
                } else {
                    retainedDrawCache.invalidate()
                }
            },
            applyGlCleanup = { tier ->
                val hadAllocatedConstrainedTargets = tier == DeviceTier.CONSTRAINED && hasAllocatedOffscreenPostTargets()
                envPasses?.updateDeviceTier(
                    tier = tier,
                    maxTextureDimension = effectiveTerrainMaxTextureDimension(),
                )
                shaders?.updateWarmupPolicy(deviceTier = tier, shadowDetail = shadowDetail)
                textures?.updateDeviceTier(tier)
                skyIblManager?.updateDeviceTier(tier)
                applyResolvedBudgetOnGlThread(lastResolvedBudget)
                if (tier == DeviceTier.CONSTRAINED) {
                    val hadPackedPbrCaches =
                        splitSpecularGpuCache.size > 0 ||
                            splitTransmissionThicknessGpuCache.size > 0 ||
                            splitClearcoatGpuCache.size > 0 ||
                            splitSheenGpuCache.size > 0 ||
                            diffuseTransmissionGpuCache.size > 0
                    flushGlesDisabledPbrCachesForTier(tier) {
                        splitSpecularPackCache.clear()
                        splitSpecularGpuCache.clear()
                        splitTransmissionThicknessPackCache.clear()
                        splitTransmissionThicknessGpuCache.clear()
                        splitClearcoatPackCache.clear()
                        splitClearcoatGpuCache.clear()
                        splitSheenPackCache.clear()
                        splitSheenGpuCache.clear()
                        diffuseTransmissionPackCache.clear()
                        diffuseTransmissionGpuCache.clear()
                    }
                    lastGlesRefractionMapsAllowed = false
                    resetLocalProbeBindingState()
                    if (hadAllocatedConstrainedTargets || hasAllocatedOffscreenPostTargets()) {
                        postBloomPass?.releaseTargets()
                        waterReflectionPass?.releaseTargets()
                        localProbeCapturePass?.releaseTargets()
                        planarMirrorPass?.releaseTargets()
                        envPasses?.releaseShadowTargets()
                        envPasses?.releaseTerrainPbrArrays()
                        envPasses?.releaseWaterRippleField()
                    }
                    if (hadPackedPbrCaches || hadAllocatedConstrainedTargets || hasAllocatedOffscreenPostTargets()) {
                        refreshGpuMemoryStatsAfterTrim()
                        refreshStatsAfterTrim()
                    }
                }
                if (shaders?.updateShaderProfile(tier) == true) {
                    drawShadowState.reset()
                }
            },
            onContextLost = ::handleContextLost,
            requeueTier = { tier ->
                val _ = pendingDeviceTier.requestIfAbsent(tier)
            },
        )
    }

    internal fun hasAllocatedOffscreenPostTargets(): Boolean = postBloomPass?.hasAllocatedTargets == true ||
        waterReflectionPass?.hasAllocatedTargets == true ||
        localProbeCapturePass?.hasAllocatedTargets == true ||
        planarMirrorPass?.hasAllocatedTargets == true ||
        envPasses?.hasAllocatedShadowTargets == true ||
        envPasses?.hasAllocatedTerrainPbrArrays == true ||
        envPasses?.hasAllocatedWaterRippleField == true

    internal fun resetLocalProbeBindingState() {
        activeLocalProbeTexId = 0
        activeLocalProbeUniforms = null
        localProbeCrossFade.reset()
    }

    internal val pendingTextureEvictions = java.util.concurrent.ConcurrentLinkedQueue<UUID>()
    internal val pendingLocalTextureEviction = java.util.concurrent.atomic.AtomicBoolean(false)
    internal val pendingMeshEvictions = java.util.concurrent.ConcurrentLinkedQueue<UUID>()
    internal val pendingLocalMeshEviction = java.util.concurrent.atomic.AtomicBoolean(false)

    override fun evictTextures(ids: Collection<UUID>) {
        if (destroyed || ids.isEmpty()) return
        for (id in ids) {
            val _ = pendingTextureEvictions.add(id)
        }
    }

    override fun evictLocalTextures() {
        if (destroyed) return
        pendingLocalTextureEviction.set(true)
    }

    override fun evictMeshes(ids: Collection<UUID>) {
        if (destroyed || ids.isEmpty()) return
        for (id in ids) {
            val _ = pendingMeshEvictions.add(id)
        }
    }

    override fun evictLocalMeshes() {
        if (destroyed) return
        pendingLocalMeshEviction.set(true)
    }

    override fun destroy() = destroyImpl()
}

/**
 * Combine `SceneStore.structuralVersion` with the monotonic `rlvaVisualEpoch` into a single
 * 64-bit cache key for local reflection probes and stationary planar mirrors. Returns
 * [structuralVersion] unchanged when [rlvaVisualEpoch] is `0L`.
 */
internal fun combineGlesReflectionCacheVersion(
    structuralVersion: Long,
    rlvaVisualEpoch: Long,
): Long = if (rlvaVisualEpoch == 0L) {
    structuralVersion
} else {
    structuralVersion xor (rlvaVisualEpoch * -7046029254386353131L)
}
