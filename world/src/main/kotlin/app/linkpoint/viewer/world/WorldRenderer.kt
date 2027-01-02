package app.linkpoint.viewer.world

import android.annotation.SuppressLint
import android.content.Context
import android.view.Choreographer
import android.view.Display
import android.view.SurfaceHolder
import android.view.SurfaceView
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.diagnostics.*
import app.linkpoint.core.env.AuroraAtmosphereFrame
import app.linkpoint.core.env.AuroraRenderSettings
import app.linkpoint.core.env.EnvSample
import app.linkpoint.core.env.WeatherFrame
import app.linkpoint.core.env.WeatherSettings
import app.linkpoint.core.scene.*
import app.linkpoint.core.terrain.HeightmapSnapshot
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.gles.DeferredSharedBufferRetirement
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.FlexiScratchBuffers
import app.linkpoint.viewer.world.shared.FramePacingTelemetry
import app.linkpoint.viewer.world.shared.FreezeFrameClock
import app.linkpoint.viewer.world.shared.MainThreadMarshal
import app.linkpoint.viewer.world.shared.OwnedDrawnGeometryTracker
import app.linkpoint.viewer.world.shared.ReadyPackedGeometry
import app.linkpoint.viewer.world.shared.RendererScratchLifecycleCoordinator
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedAvatarRevealCoordinator
import app.linkpoint.viewer.world.shared.SharedGeometryKey
import app.linkpoint.viewer.world.shared.SharedMorphTargetBufferCache
import app.linkpoint.viewer.world.shared.SharedParticleStepCoordinator
import app.linkpoint.viewer.world.shared.SharedPendingRayTarget
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SharedSurfaceFrameRateApplier
import app.linkpoint.viewer.world.shared.ThrottledPssSampler
import app.linkpoint.viewer.world.shared.VirtualAccessibilityTarget
import app.linkpoint.viewer.world.shared.WindowFrameMetricsBridge
import com.google.android.filament.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/**
 * Draws the region with Filament: prims and meshes from the scene store, full avatars
 * (skinned system bodies, Bakes on Mesh, `.anim` keyframe blending, VisualParams morphs,
 * Animesh, and rigged/rigid body attachments), particles, 3D beacons, terrain and water.
 */
class WorldRenderer(
    internal val context: Context,
    session: ViewerSession,
    meshes: MeshFetcher,
    textureFetcher: app.linkpoint.core.image.TextureFetcher,
    sculpts: SculptFetcher,
    internal val materialFetcher: MaterialFetcher,
    animFetcher: AnimFetcher? = null,
    internal val predictivePreloader: PredictiveTexturePreloader = PredictiveTexturePreloader(),
    sharedPool: SharedRenderResourcePool = SharedRenderResourcePool(),
    internal val legacyMaterialFetcher: LegacyMaterialFetcher? = null,
    preloadedCorePayloads: Map<String, PreparedMaterialPayload>? = null,
    deferOptionalMaterials: Boolean = preloadedCorePayloads != null,
    requestedFilamentApi: FilamentBackendApi = FilamentBackendApi.OPENGL_ES,
    memoryBudgetProfile: MemoryBudgetProfile = MemoryBudgetProfile.forAndroidContext(context),
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    internal val audioPcmTapProvider: VideoAudioPcmTapProvider? = null,
    multiHudState: MultiHudState = MultiHudState(
        minScale = HUD_SCALE_MIN,
        maxScale = HUD_SCALE_MAX,
        maxOffset = HUD_OFFSET_MAX,
    ),
    onHudStateMutated: (immediate: Boolean) -> Unit = {},
) : BaseWorldRenderEngine(
    session = session,
    meshes = meshes,
    sculpts = sculpts,
    sharedPool = sharedPool,
    memoryBudgetProfile = memoryBudgetProfile,
    deviceTier = deviceTier,
    multiHudState = multiHudState,
    onHudStateMutated = onHudStateMutated,
    pickerThreadName = "linkpoint-world-picker",
    initialForceSync = false,
    initialCameraPose = CameraPose(Vec3(120f, 128f, 32f), Vec3(128f, 128f, 31f), Vec3(0f, 0f, 1f)),
),
    SurfaceHolder.Callback,
    Choreographer.FrameCallback {
    private var _avatarEffectsDelegate: WorldRendererAvatarEffectsDelegate? = WorldRendererAvatarEffectsDelegate(this)
    internal val avatarEffectsDelegate: WorldRendererAvatarEffectsDelegate
        get() = _avatarEffectsDelegate ?: WorldRendererAvatarEffectsDelegate(this).also { _avatarEffectsDelegate = it }
    private var _diagnosticsDelegate: WorldRendererDiagnosticsDelegate? = WorldRendererDiagnosticsDelegate(this)
    internal val diagnosticsDelegate: WorldRendererDiagnosticsDelegate
        get() = _diagnosticsDelegate ?: WorldRendererDiagnosticsDelegate(this).also { _diagnosticsDelegate = it }
    private var _environmentDelegate: WorldRendererEnvironmentDelegate? = WorldRendererEnvironmentDelegate(this)
    internal val environmentDelegate: WorldRendererEnvironmentDelegate
        get() = _environmentDelegate ?: WorldRendererEnvironmentDelegate(this).also { _environmentDelegate = it }
    private var _frameLoopDelegate: WorldRendererFrameLoopDelegate? = WorldRendererFrameLoopDelegate(this)
    internal val frameLoopDelegate: WorldRendererFrameLoopDelegate
        get() = _frameLoopDelegate ?: WorldRendererFrameLoopDelegate(this).also { _frameLoopDelegate = it }
    private var _hudDelegate: WorldRendererHudDelegate? = WorldRendererHudDelegate(this)
    internal val hudDelegate: WorldRendererHudDelegate
        get() = _hudDelegate ?: WorldRendererHudDelegate(this).also { _hudDelegate = it }
    private var _materialTextureDelegate: WorldRendererMaterialTextureDelegate? = WorldRendererMaterialTextureDelegate(this)
    internal val materialTextureDelegate: WorldRendererMaterialTextureDelegate
        get() = _materialTextureDelegate ?: WorldRendererMaterialTextureDelegate(this).also { _materialTextureDelegate = it }
    private var _particleDelegate: WorldRendererParticleDelegate? = WorldRendererParticleDelegate(this)
    internal val particleDelegate: WorldRendererParticleDelegate
        get() = _particleDelegate ?: WorldRendererParticleDelegate(this).also { _particleDelegate = it }
    private var _sceneSyncDelegate: WorldRendererSceneSyncDelegate? = WorldRendererSceneSyncDelegate(this)
    internal val sceneSyncDelegate: WorldRendererSceneSyncDelegate
        get() = _sceneSyncDelegate ?: WorldRendererSceneSyncDelegate(this).also { _sceneSyncDelegate = it }

    override val backend: RenderEngineBackend = RenderEngineBackend.FILAMENT

    private var resolvedSoftwareGles: Boolean = false
    internal val engineInitResult: FilamentEngineInitResult<Engine> = createWorldFilamentEngineInitResult(
        context = context,
        requestedFilamentApi = requestedFilamentApi,
        deviceTier = deviceTier,
        memoryBudgetProfile = memoryBudgetProfile,
        onResolvedSoftwareOpenGlEs = { resolvedSoftwareGles = it },
    )
    internal val isSoftwareGlRenderer: Boolean = resolvedSoftwareGles
    internal val engine: Engine = engineInitResult.engine
    val activeFilamentApi: FilamentBackendApi = engineInitResult.activeApi
    val vulkanFallbackReason: RenderFallbackReason? = engineInitResult.fallbackReason
    val isAsynchronousModeEnabled: Boolean = engineInitResult.asynchronousModeEnabled
    internal val capabilities = WorldRendererCapabilities(context, activeFilamentApi)
    override val gpuSkinningSupportedState: StateFlow<Boolean?> =
        MutableStateFlow<Boolean?>(capabilities.gpuSkinningSupported).asStateFlow()
    internal val postProcessingSupported: Boolean =
        activeFilamentApi != FilamentBackendApi.OPENGL_ES ||
            RenderBackendProbe.isPostProcessingSupportedOnOpenGlEs(context)
    internal val renderer: Renderer = engine.createRenderer()
    internal val scene: Scene = engine.createScene()
    internal val view: View = engine.createView()
    internal val secondaryViews: SecondaryFilamentViewPool<View> = createSecondaryViews()
    internal val cameraEntity = EntityManager.get().create()
    internal val camera: Camera = engine.createCamera(cameraEntity)
    internal val pendingSwapChainDrainRunnable: Runnable = Runnable {
        if (!destroyed) {
            swapChainCoordinator.drainPending()
        }
    }
    internal val swapChainCoordinator: SwapChainLifecycleCoordinator<SwapChain> = createSwapChainCoordinator()
    internal val _videoRecordingState = MutableStateFlow(
        VideoRecordingSnapshot(resolution = VideoResolution.defaultForTier(deviceTier)),
    )

    @Volatile internal var videoRecorder: ViewportVideoRecorder? = null

    override val supportsViewportVideoRecording: Boolean = true
    override val videoRecordingState: StateFlow<VideoRecordingSnapshot> = _videoRecordingState.asStateFlow()

    @Volatile
    override var freezeFrameEnabled: Boolean = false

    override fun startVideoRecording(
        resolution: VideoResolution,
        metadata: SnapshotMetadata?,
        audioMode: VideoAudioMode,
        captureMode: app.linkpoint.core.scene.VideoCaptureMode,
        timelapseConfig: app.linkpoint.core.scene.TimelapseConfig?,
        onTimelapseFrameEncoded: ((Int) -> Unit)?,
    ): Boolean = startVideoRecordingImpl(
        resolution = resolution,
        metadata = metadata,
        audioMode = audioMode,
        captureMode = captureMode,
        timelapseConfig = timelapseConfig,
        onTimelapseFrameEncoded = onTimelapseFrameEncoded,
    )

    override fun stopVideoRecording(reason: VideoStopReason) {
        videoRecorder?.stop(reason)
        if (videoRecorder?.state?.value?.state != VideoRecordingState.ARMED_REPLAY) {
            secondaryViews.release(SecondaryViewRole.VIDEO_RECORDING)
        }
    }

    override fun armReplayBuffer(
        resolution: VideoResolution,
        windowSeconds: Int,
        audioMode: VideoAudioMode,
    ): Boolean = armReplayBufferImpl(resolution, windowSeconds, audioMode)

    override fun disarmReplayBuffer(reason: VideoStopReason) {
        videoRecorder?.disarmReplayBuffer(reason)
        if (videoRecorder?.state?.value?.state != VideoRecordingState.RECORDING) {
            secondaryViews.release(SecondaryViewRole.VIDEO_RECORDING)
        }
    }

    override fun saveReplayClip(metadata: SnapshotMetadata?): Boolean = saveReplayClipImpl(metadata)

    override suspend fun extractTrailingReplayMp4(trailingDurationMs: Long): ReplayMicroVideoClip? = extractTrailingReplayMp4Impl(trailingDurationMs)

    internal var lastBackgroundWarmupNanos: Long = 0L
    internal var lastRetiredReclaimNanos: Long = 0L
    internal val textureDestroyer = FilamentTextureDestroyer(engine)
    internal val materials = createMaterials(preloadedCorePayloads, deferOptionalMaterials)
    internal val gpuTextures = createGpuTextures(textureFetcher)
    internal val syntheticPbrFormatProfile: SyntheticPbrFormatProfile = probeSyntheticPbrFormatProfile(engine)
    internal val textureFetcherRef = textureFetcher
    val lighting = Lighting()
    // The flat-colour skybox is handed directly to ReflectionsManager below, which
    // owns every world skybox transition (initial flat -> cubemap -> uninstalled flat).

    internal val drawn = HashMap<Long, Drawn>()
    internal val neighborDrawn = HashMap<app.linkpoint.viewer.world.shared.RegionObjectKey, Drawn>()
    internal val textureDependencyIndex = app.linkpoint.viewer.world.shared.SharedTextureDependencyIndex()
    internal val scratchAffectedTextureKeys = HashSet<app.linkpoint.viewer.world.shared.RegionObjectKey>()
    internal val neighborTrimCooldown = app.linkpoint.viewer.world.shared.NeighborTrimCooldown()
    internal val ownedDrawnGeometryTracker = OwnedDrawnGeometryTracker()
    internal val staticInstancePool = StaticInstancePool(this)
    internal val preparedStaticCandidateCache = PreparedStaticCandidateCache<CachedPreparedStaticCandidate>()
    internal val visibleStaticCandidateIds = HashSet<Long>()
    internal val deferredPooledStaticIds = HashSet<Long>()
    internal var readyAttachmentsVersion: Long = 0L
    internal val scratchTx = FloatArray(16)
    internal val ownerTransformCache = SharedAvatarPoseCoordinator.OwnerTransformCache()
    internal val attachmentTransformScratch = SharedAvatarPoseCoordinator.AttachmentWorldTransformScratch()
    internal val animatedDrawnIds = HashSet<Long>()
    internal val animeshCullRadii = HashMap<Long, Float>()
    internal val animeshCullRadiusLookup: (Long) -> Float? = { animeshCullRadii[it] }

    internal val flexDrawnIds = HashSet<Long>()
    internal val flexiScratch = FlexiScratchBuffers()
    internal var flexiFrameCounter = 0L
    internal val texAnimDrawnIds = ArrayList<Long>()
    internal val texAnimUvScratch = FloatArray(TextureAnimParams.UV_SCRATCH_SIZE)
    internal var texAnimFrameCounter = 0L
    internal val multiFaceBlendDrawn = ArrayList<Drawn>()
    internal val initialPosedBoundsScratch = FloatArray(MeshSkinner.POSED_BOUNDS_SCRATCH_SIZE)
    internal val cpuSkinRequiredIds = HashSet<Long>()
    internal var hasPendingStreams = false
    internal val frameTelemetry = FramePacingTelemetry(
        gpuDurationSource = FramePerformanceTelemetry.GPU_SOURCE_FILAMENT_SWAPCHAIN_COMPLETION_WALL_TIME,
        drawTelemetryScope = FramePerformanceTelemetry.DRAW_SCOPE_CULLED_CPU_ESTIMATE,
    )
    internal val frameMetricsBridge = WindowFrameMetricsBridge(frameTelemetry) { currentVSyncDecision.targetFps }
    internal val pssSampler = ThrottledPssSampler(frameTelemetry)
    internal val gpuCompletionTracker = FilamentGpuCompletionTracker()
    internal val drainedGpuDurationsScratch = LongArray(FilamentGpuCompletionTracker.DEFAULT_MAX_SLOTS)
    internal var frameSyncPhaseNs: Long = 0L
    internal var frameAvatarSkinPhaseNs: Long = 0L
    internal var frameUiPhaseNs: Long = 0L
    internal var frameSwapPhaseNs: Long = 0L
    internal var cachedDrawnDrawCalls: Int = 0
    internal var cachedDrawnTriangleCount: Int = 0
    internal var cachedShadowCasterDrawCalls: Int = 0
    internal var cachedShadowCasterTriangleCount: Int = 0
    internal var hasVisibleCandidateSnapshot: Boolean = false
    internal var lastDrawLoadCameraSignature: Long = Long.MIN_VALUE
    internal val frameDrawLoad = FilamentDrawLoadAccumulator()
    internal val currentBudget: AdaptiveFrameGovernor.BudgetSnapshot get() = framePacing.currentBudget

    override fun effectiveLodFactor(): Float = effectiveWorldLodFactor(lodFactor, currentBudget.lodScaleMultiplier, deviceTier)
    internal val performanceHintController = RenderPerformanceHintController.create(context)
    internal val bgPrepWorker = createBgPrepWorker()
    internal val geometryWorker = createGeometryWorker()
    internal val readyFlexGeometry = LinkedHashMap<SharedGeometryKey.Prim, ReadyPackedGeometry>(16, 0.75f, true)
    internal var readyFlexGeometryBytes: Long = 0L
    internal var cachedHeightmapSnapshot: HeightmapSnapshot? = null
    internal var cachedHeightmapSnapshotVersion: Int = -1

    private var _lightState: WorldRendererLightState? = WorldRendererLightState()
    internal val lightState: WorldRendererLightState
        get() = _lightState ?: WorldRendererLightState().also { _lightState = it }
    internal var lastLightRegionHandle = 0L
    internal val legacyBumpCacheLazy = lazy(LazyThreadSafetyMode.NONE) {
        FilamentLegacyBumpCache(engine = engine, gpuTextures = gpuTextures, textureDestroyer = textureDestroyer)
    }
    internal val splitSpecularGpuCacheLazy = lazy(LazyThreadSafetyMode.NONE) { createSplitSpecularGpuCache() }
    internal val splitTransmissionThicknessGpuCacheLazy = lazy(LazyThreadSafetyMode.NONE) { createSplitTransmissionThicknessGpuCache() }
    internal val splitClearcoatGpuCacheLazy = lazy(LazyThreadSafetyMode.NONE) { createSplitClearcoatGpuCache() }
    internal val splitSheenGpuCacheLazy = lazy(LazyThreadSafetyMode.NONE) { createSplitSheenGpuCache() }
    internal val ormRepackGpuCacheLazy = lazy(LazyThreadSafetyMode.NONE) { createOrmRepackGpuCache() }
    internal val clearcoatIridescenceGpuCacheLazy = lazy(LazyThreadSafetyMode.NONE) { createClearcoatIridescenceGpuCache() }
    internal val diffuseTransmissionGpuCacheLazy = lazy(LazyThreadSafetyMode.NONE) { createDiffuseTransmissionGpuCache() }

    private var _gpuMemoryBreakdown: app.linkpoint.viewer.world.shared.GpuMemoryBreakdown? = app.linkpoint.viewer.world.shared.GpuMemoryBreakdown()
    internal val gpuMemoryBreakdown: app.linkpoint.viewer.world.shared.GpuMemoryBreakdown
        get() = _gpuMemoryBreakdown ?: app.linkpoint.viewer.world.shared.GpuMemoryBreakdown().also { _gpuMemoryBreakdown = it }

    internal fun totalTrackedGpuTextureBytes(): Long = computeGpuMemoryBreakdown().textureBytes

    internal val primCache = createPrimCache()
    internal val foliageCache = createFoliageCache()
    internal val meshCache = createMeshCache()
    internal val riggedCompactedActiveJoints = HashMap<RiggedMeshCacheKey, IntArray>()
    internal val riggedCompactedJointBounds = HashMap<RiggedMeshCacheKey, MeshSkinner.JointBounds>()
    internal val sharedAvatarMorphTargetBufferCache = SharedMorphTargetBufferCache<MorphTargetBuffer>()
    internal var jellyDollSilhouetteFaces: List<GpuFace>? = null
    private var _pendingRetiredJellyDollSilhouetteFaces: MutableSet<GpuFace>? =
        DeferredSharedBufferRetirement.newPendingSet()
    internal val pendingRetiredJellyDollSilhouetteFaces: MutableSet<GpuFace>
        get() = _pendingRetiredJellyDollSilhouetteFaces
            ?: DeferredSharedBufferRetirement.newPendingSet<GpuFace>().also { _pendingRetiredJellyDollSilhouetteFaces = it }
    internal val riggedMeshCache = createRiggedMeshCache()
    internal val sculptCache = createSculptCache()
    internal val particleStepCoordinator = SharedParticleStepCoordinator()
    internal val particleStepBatches = ParticleBatchSet()
    internal val particleLeftScratch = FloatArray(3)
    internal val particleUpScratch = FloatArray(3)
    internal val tm get() = engine.transformManager
    internal val rm get() = engine.renderableManager
    internal val batchScope = FilamentBatchScope { tm }
    internal val sceneAddBatch = EntityBatchBuffer()
    internal val sceneRemoveBatch = EntityBatchBuffer()
    internal val pendingEvictedDrawn = ArrayList<Drawn>()

    internal val environmentRenderer = createEnvironmentRenderer()
    internal val causticsTintScratch = FloatArray(3)
    internal val weatherRenderer = WeatherRenderer(engine, scene, materials, deviceTier = deviceTier)
    internal var studioSkybox: Skybox? = null
    internal var appliedStudioBackdrop: StudioBackdropMode = StudioBackdropMode.WORLD
    internal var appliedTransparentPassthrough: Boolean = false
    internal var appliedArCoreBackdrop: Boolean = false
    internal var appliedWindowSwapChainFlags: Long = SwapChainFlags.CONFIG_DEFAULT
    internal val studioLightEntities: IntArray = IntArray(app.linkpoint.core.scene.StudioLightSlot.entries.size)
    internal val _studioLightThermalCapActive = MutableStateFlow(false)
    override val studioLightThermalCapActive: StateFlow<Boolean> =
        _studioLightThermalCapActive.asStateFlow()
    internal val _liveDofFocusDistanceMeters = MutableStateFlow(CinematicLookSettings.DEFAULT.dofFocusDistanceMeters)
    override val liveDofFocusDistanceMeters: StateFlow<Float> =
        _liveDofFocusDistanceMeters.asStateFlow()
    internal val postProcessState = WorldRendererPostProcessState(
        engine = engine,
        usesLowTierLitMaterials = materials.usesLowTierLitMaterials,
    )
    internal var appliedDofEnabled: Boolean = false
    internal var appliedDofPlan: FilamentDepthOfFieldPlan? = null
    internal var appliedPostProcessingEnabled: Boolean? = null
    internal var appliedPostProcessPlan: FilamentPostProcessPlan? = null
    internal var appliedQualityPostOptions: WorldRenderOptimization.QualityPostOptionsProfile? = null
    internal var appliedResolvedTaaOptions: FilamentTaaQualityPlan? = null
    internal var appliedResolvedSsaoOptions: ResolvedWorldViewSsaoOptions? = null
    internal var appliedBloomEnabled: Boolean = false
    internal val waterPrimRenderer = WaterPrimRenderer(engine, scene, materials, gpuTextures)
    internal val refractionPass = RefractionPass(engine, scene, camera, textureDestroyer = textureDestroyer)
    internal val sceneDepthPass = SceneDepthPass(engine, scene, camera, textureDestroyer = textureDestroyer)
    internal val godRaysPass = GodRaysPass(engine, scene, camera, materials, textureDestroyer = textureDestroyer)
    internal val projectorShadowPass = ProjectorShadowPass(engine, scene, textureDestroyer = textureDestroyer)
    internal val projectorGoboAtlasPass = ProjectorGoboAtlasPass(engine, { materials.ensureProjectorGoboBlitMaterial() }, textureDestroyer)
    internal val cubemapGgxPrefilterPass = CubemapGgxPrefilterPass(engine = engine, materialProvider = { materials.probeGgxPrefilter }, textureDestroyer = textureDestroyer)
    internal val localProbeCapturePass = LocalProbeCapturePass(
        engine = engine,
        scene = scene,
        textureDestroyer = textureDestroyer,
        prefilterMaterialProvider = { materials.probeGgxPrefilter },
        sharedPrefilterPass = cubemapGgxPrefilterPass,
        isVulkanBackend = activeFilamentApi == FilamentBackendApi.VULKAN,
    )
    internal val planarMirrorPass = PlanarMirrorPass(engine = engine, scene = scene, textureDestroyer = textureDestroyer, gpuMipmapsSupported = gpuMipmapGenerationSupported)
    internal val waterPlanarReflectionPass = WaterPlanarReflectionPass(engine = engine, scene = scene, textureDestroyer = textureDestroyer, gpuMipmapsSupported = gpuMipmapGenerationSupported)
    internal var refractionPassLeft: RefractionPass? = null
    internal var refractionPassRight: RefractionPass? = null
    internal val offscreenState = WorldRendererOffscreenState(this)

    /**
     * Attach a background-prepared optional material on the Filament main thread.
     * Safe to invoke after [destroy] (no-op).
     */
    fun attachOptionalMaterial(name: String, payload: PreparedMaterialPayload): Boolean = attachOptionalMaterialImpl(name, payload)

    /**
     * Returns optional or tier-deferred materials enabled for [tier] that are not yet loaded on
     * this renderer (used by `WorldScreen` on runtime [DeviceTier] upgrades).
     */
    fun missingMaterialsForTier(tier: DeviceTier): List<String> = if (destroyed) emptyList() else materials.missingMaterialsForTier(tier)

    /**
     * Trigger background Filament shader variant warmup for an attached optional material.
     * Safe to invoke after [destroy] (no-op returning `false`).
     */
    fun warmOptionalMaterialVariant(name: String): Boolean = warmOptionalMaterialVariantImpl(name)

    /** Cancel any pending background shader variant warmup callbacks on cancellation or disposal. */
    fun cancelPendingMaterialWarmups() {
        materials.cancelPendingWarmups()
    }

    internal val avatarRenderer = AvatarRenderer(engine, animFetcher, sharedPool)
    internal val scratchLifecycleCoordinator: RendererScratchLifecycleCoordinator = createScratchLifecycleCoordinator()
    internal val avatarRevealCoordinator = SharedAvatarRevealCoordinator()
    internal val pendingRiggedAttachmentOwners = HashSet<Long>()

    internal val avatarSilhouetteOverlays = HashMap<Long, AvatarSilhouetteOverlay>()
    internal val loadingAvatarSilhouetteMaterials = HashMap<Long, Pair<MaterialInstance, Boolean>>()
    internal val ibl = IndirectLightManager(
        onDiffuseShIrradianceChanged = { sh12 ->
            materials.rebindIblDiffuseSh(sh12)
        },
    )
    internal val reflections = createReflectionsManager()

    /**
     * The directional sun light for the lit material (design §6, Lumiya P3 s31 splice,
     * step 5). A lit material with no light in the scene is black, and with the
     * dynamic-sky toggle off the IndirectLight is gone — so the sun must be a real
     * scene light, not a shader parameter. Direction and colour follow [lighting],
     * which EnvironmentRenderer updates from the same sample each sync; the intensity
     * is a normalized (non-physical) 3.0, in the same family as the noon IBL
     * intensity (~1.5) — see the design note, not Filament physical lux.
     */
    internal val sunEntity = EntityManager.get().create()
    internal val lm get() = engine.lightManager
    internal var latestEnvSample: EnvSample = session.environment.value.sample(System.currentTimeMillis() / 1000.0)
    internal var latestAuroraFrame: AuroraAtmosphereFrame? = null
    internal val sharedTerrainPbrResources = createSharedTerrainPbrResources()
    internal val terrain = createTerrainRenderer()
    internal val terrainCoordinator = MultiRegionTerrainCoordinator(root = terrain)
    internal val particleBatches = ArrayList<FilamentParticleBatchSlot>()
    internal val particleSceneIrradiance = FloatArray(3) { 1f }
    internal var activeParticleSceneDepthTexture: Texture? = null
    internal var hasActiveParticlesThisFrame: Boolean = false

    /** Active 3D Area Search beacon rendered as a translucent glowing sky column. */
    @Volatile override var activeBeacon: WorldBeacon? = null

    /** Optional 360-degree cubemap face pose override while capturing a panorama. */
    @Volatile override var cubemapPoseOverride: CameraPose? = null
        set(value) {
            if (field != value) {
                val previousPose = field
                field = value
                if (WorldRenderOptimization.shouldMarkQualityPostDirtyOnCubemapTransition(previousPose, value)) {
                    qualityPostDirty = true
                }
                if (cubemapCapture.onPoseOverrideChanged(value)) {
                    forceSync = true
                    framePacing.resetPresentedTimestamp()
                }
            }
        }

    override suspend fun awaitCubemapFaceReady(timeoutMs: Long): Boolean = cubemapCapture.awaitFaceReady(timeoutMs)

    /** Non-destructive live render visibility filter controlled by the Developer Mode 3D Inspector. */
    @Volatile override var renderDebugFilter: RenderDebugFilter = RenderDebugFilter()
        set(value) {
            if (field != value) {
                field = value
                val labels: app.linkpoint.viewer.world.shared.SharedProjectedWorldLabelCoordinator? = projectedLabels
                labels?.renderMetadataMask = value.effectiveRenderMetadataMask
                labels?.renderMetadataRangeMeters = value.renderMetadataRangeMeters
                dynamicResDirty = true
                forceSync = true
                terrainCoordinator.setVisibility(
                    showRoot = value.showTerrain,
                    showNeighbors = value.showTerrain && value.isolatedLocalId == null,
                )
                environmentRenderer.setLayerVisibility(
                    showSky = value.showSky,
                    showWater = value.showWater,
                    showCloudsAndStars = value.showCloudsAndStars,
                )
            }
        }

    /** Currently selected/inspected object local IDs exempt from screen-space size culling. */
    @Volatile override var selectedLocalIds: Set<Long> = emptySet()
        set(value) {
            if (field != value) {
                field = if (value.isEmpty()) emptySet() else HashSet(value)
                bgPrepWorker.invalidate()
                forceSync = true
            }
        }

    /** Currently highlighted parcel object local IDs from `ParcelSelectObjects` / `ForceObjectSelect`. */
    @Volatile override var parcelHighlightedLocalIds: Set<Long> = emptySet()
        set(value) {
            if (field != value) {
                field = if (value.isEmpty()) emptySet() else HashSet(value)
                forceSync = true
            }
        }

    override fun residentBytesForTexture(id: UUID): Long? = gpuTextures.residentBytesForTexture(id)

    override fun textureConsoleSnapshot(maxEntries: Int): TextureConsoleSnapshot = gpuTextures.textureConsoleSnapshot(maxEntries)

    internal val physicsOverlayRenderer = FilamentPhysicsOverlayRenderer(session, meshes)
    internal val arrayGhostOverlayRenderer = FilamentArrayGhostOverlayRenderer()
    internal val sitTargetGhostOverlayRenderer = FilamentSitTargetGhostOverlayRenderer()
    internal val parcelHighlightOverlayRenderer = FilamentParcelHighlightOverlayRenderer(session)
    internal val renderMetadataOverlayRenderer = FilamentRenderMetadataOverlayRenderer(session)
    internal val parcelOverlayEntities = ArrayList<Int>()
    internal val parcelOverlayFaces = ArrayList<GpuFace>()
    internal var beaconFace: GpuFace? = null
    internal val categoryBeaconEntities = ArrayList<Int>()
    internal val categoryBeaconMaterials = java.util.EnumMap<BeaconCategory, MaterialInstance>(BeaconCategory::class.java)
    internal var objectUpdateBlipFace: GpuFace? = null
    private var _overlayState: WorldRendererOverlayState? = WorldRendererOverlayState()
    internal val overlayState: WorldRendererOverlayState
        get() = _overlayState ?: WorldRendererOverlayState().also { _overlayState = it }

    override fun updateRenderDebugFilter(transform: (RenderDebugFilter) -> RenderDebugFilter) {
        renderDebugFilter = transform(renderDebugFilter)
        forceSync = true
    }

    override fun resetRenderDebugFilter(preserveMouselookPref: Boolean) {
        val mouselookPref = if (preserveMouselookPref) {
            renderDebugFilter.mouselookSelfVisibility
        } else {
            MouselookSelfVisibility.HIDE_ALL
        }
        val keepFriendsOnly = if (preserveMouselookPref) renderDebugFilter.renderFriendsOnly else false
        renderDebugFilter = RenderDebugFilter(
            mouselookSelfVisibility = mouselookPref,
            renderFriendsOnly = keepFriendsOnly,
        )
        forceSync = true
    }

    internal override fun isEffectiveThermalThrottlingActive(): Boolean = appliedThermalTier == ThermalHeadroomTier.THROTTLED ||
        displayPowerMonitor.telemetry.value.powerState.thermalThrottling

    protected override fun resolveEffectiveStereoPreviewActive(): Boolean = isEffectiveStereoPreviewActive()

    protected override fun avatarPoseFor(localId: Long): AvatarPose? = avatarRenderer.poseFor(localId)

    protected override fun animeshPoseFor(localId: Long): AvatarPose? = avatarRenderer.animeshPoseFor(localId)

    protected override fun pickHudAt(x: Float, y: Float, viewWidth: Int, viewHeight: Int): HudPickHit? = hudRenderer.pickAt(x, y, viewWidth, viewHeight)

    protected override fun pickSpecificHud(
        hudRootId: Long,
        x: Float,
        y: Float,
        viewWidth: Int,
        viewHeight: Int,
        targetLocalId: Long?,
    ): HudPickHit? = hudRenderer.pickHud(hudRootId, x, y, viewWidth, viewHeight, targetLocalId)

    protected override fun tapHud(x: Float, y: Float, viewWidth: Int, viewHeight: Int): app.linkpoint.viewer.world.shared.HudTapOutcome = hudRenderer.onTap(x, y, viewWidth, viewHeight)

    protected override fun activateVirtualHudPrim(
        localId: Long,
        centerX: Float,
        centerY: Float,
        viewWidth: Int,
        viewHeight: Int,
    ): Boolean = hudRenderer.activateVirtualPrim(localId, centerX, centerY, viewWidth, viewHeight)

    protected override fun buildDiagnosticRayTargets(pose: CameraPose, fovDegrees: Float): List<SharedPendingRayTarget> = buildDiagnosticRayTargetsOnMainThread(pose, fovDegrees)

    protected override fun applyAvatarComplexitySettings(
        maxArc: Int,
        overrides: Map<UUID, AvatarRenderOverride>,
        alwaysShowFriends: Boolean,
        friendIds: Set<UUID>,
    ) {
        avatarRenderer.maxAvatarComplexity = maxArc
        avatarRenderer.avatarOverrides = overrides
        avatarRenderer.alwaysShowFriends = alwaysShowFriends
        avatarRenderer.friendAvatarIds = friendIds
    }

    protected override fun computeEffectiveMaxAvatarComplexity(): Int = effectiveMaxAvatarComplexity()

    protected override fun setBackendGriefGuard(coordinator: GriefGuardCoordinator?) {
        avatarRenderer.griefGuard = coordinator
    }

    protected override fun setBackendForceJellyDollNonSelf(force: Boolean) {
        avatarRenderer.forceJellyDollNonSelf = force
    }

    protected override fun backendAvatarComplexityOf(avatarId: UUID): AvatarComplexityReport? = avatarRenderer.complexityReportFor(avatarId)

    protected override var backendOnSelfComplexityUpdated: ((AvatarComplexityReport?) -> Unit)?
        get() = avatarRenderer.onSelfComplexityUpdated
        set(value) {
            avatarRenderer.onSelfComplexityUpdated = value
        }

    protected override fun backendSelfComplexityReport(): AvatarComplexityReport? = avatarRenderer.selfComplexityReport()

    protected override var backendOnNearbyComplexityUpdated: ((Map<UUID, AvatarComplexityReport>) -> Unit)?
        get() = avatarRenderer.onNearbyComplexityUpdated
        set(value) {
            avatarRenderer.onNearbyComplexityUpdated = value
        }

    protected override fun backendNearbyComplexityReports(): Map<UUID, AvatarComplexityReport> = avatarRenderer.nearbyComplexityReports()

    protected override fun drawnFaceCount(localId: Long): Int? = drawn[localId]?.faces?.let { LlMesh.faceSlotCountOf(it) { face -> face.faceIndex } }

    protected override fun isDrawnRiggedAttachment(localId: Long): Boolean = drawn[localId]?.isRiggedAttachment == true

    internal var lastAppliedFov = 60.0
    internal var lastStereoApplied = false
    internal var screenOverlayLayerEnabled = true

    internal var frustumCuller: FrustumCuller? = null
    internal val freezeFrameClock = FreezeFrameClock()
    internal var lastFreezeRegionHandle: Long = 0L
    internal val elapsedSeconds: Float
        get() = freezeFrameClock.elapsedSeconds
    internal val envTimeSeconds: Float
        get() = freezeFrameClock.envTimeSeconds

    /** Optional listener notified of camera pose each frame for Ears-at-Camera 3D audio. */
    @Volatile override var onCameraPoseUpdated: ((pose: CameraPose) -> Unit)? = null

    @Volatile override var onSpatialPoseUpdated: ((pose: CameraPose, avatarPos: Vec3) -> Unit)? = null

    /**
     * One-shot callback invoked once after Filament's backend completes the first window frame
     * (via [SwapChain.setFrameCompletedCallback] dispatched on [mainHandler]).
     */
    internal val firstFrameGate = FirstFrameSignalGate()
    internal val regionFirstFrameGate = RegionFirstFrameSignalGate()
    var onFirstFrameRendered: (() -> Unit)?
        get() = firstFrameGate.onFirstFrameRendered
        set(value) {
            firstFrameGate.onFirstFrameRendered = value
        }
    internal val firstFrameCompletedRunnable: Runnable = Runnable {
        if (destroyed) return@Runnable
        if (firstFrameGate.onBackendFrameCompleted()) {
            app.linkpoint.viewer.world.shared.WorldFrameTrace.first3DFrame {}
        }
        if (regionFirstFrameGate.onBackendFrameCompleted()) {
            app.linkpoint.viewer.world.shared.WorldFrameTrace.regionFirst3DFrame {}
        }
    }
    internal val firstFrameCallbackTracker: FirstFrameSwapChainCallbackTracker<SwapChain> = createFirstFrameCallbackTracker()
    internal val monoOffscreenTargetSize = MonoOffscreenTargetSizeCoordinator()

    internal fun clearFirstFrameCallback() {
        firstFrameCallbackTracker.clear()
    }

    internal fun clearFirstFrameCallbackIfMatches(swapChain: SwapChain) {
        val _ = firstFrameCallbackTracker.clearIfMatches(swapChain)
    }

    /**
     * Dynamic-sky IBL flag (design §6; Settings → Graphics, default on). Written from
     * the UI thread (WorldScreen collects ViewerHost.dynamicSkyIbl); read on the render
     * thread in [syncEnvironment], which performs the transition itself — off tears the
     * IndirectLight and the cubemap skybox down, on rebuilds them on the next sync —
     * so no cross-thread teardown ever happens.
     */
    @Volatile override var dynamicSkyIbl: Boolean = true

    /** Keep a 1x1 headless SwapChain ticking at ~2 Hz while backgrounded so uploads stay warm. */
    @Volatile override var backgroundWarmupEnabled: Boolean = true

    @Volatile override var pocketModeEnabled: Boolean = false

    /**
     * Shadow detail (design §6, E-7 sun shadows + E-3 spot shadows;
     * Settings → Graphics): the viewer's `RenderShadowDetail` — 0 None,
     * 1 Sun/Moon, 2 Sun/Moon + Projectors. Default 2 (viewer default);
     * sun shadows run iff ≥ 1 (the Filament CSM, [syncSunShadows]),
     * spot shadows run iff ≥ 2. Written from the UI thread (WorldScreen
     * collects ViewerHost.shadowDetail); read on the render thread in
     * [syncLights] (spots) and [syncEnvironment] (sun).
     */
    @Volatile override var shadowDetail: Int = SHADOW_DETAIL_DEFAULT

    /** Directional sun/moon shadow-map resolution multiplier (0.5x..1.5x). */
    @Volatile override var shadowResolutionScale: Float = SHADOW_RESOLUTION_SCALE_DEFAULT

    /** Hardware GPU bone skinning toggle (uses Filament's skinning variant of core prim materials). */
    @Volatile override var gpuSkinningEnabled: Boolean = true

    /**
     * Glow / bloom (design §6, E-5; Settings → Graphics): the viewer's
     * `RenderGlow`. Default on (viewer default); off restores the
     * post-processing-off view. Written from the UI thread (WorldScreen
     * collects ViewerHost.glowOn); read on the render thread in
     * [syncEnvironment] via [syncGlow].
     */
    @Volatile override var glowOn: Boolean = GLOW_DEFAULT

    @Volatile internal var qualityPostDirty: Boolean = true

    override fun onStereoPreviewEnabledChanged(enabled: Boolean) {
        qualityPostDirty = true
    }

    /** Filament anti-aliasing mode (`Off`, `FXAA`, `TAA`, `MSAA 4x`). */
    @Volatile override var antiAliasingMode: AntiAliasingMode = AntiAliasingMode.DEFAULT
        set(value) {
            if (field != value) {
                field = value
                qualityPostDirty = true
            }
        }

    /** Filament Screen-Space Ambient Occlusion quality (`Off`, `Low`, `Medium`, `High`). */
    @Volatile override var ssaoQuality: SsaoQuality = SsaoQuality.DEFAULT
        set(value) {
            if (field != value) {
                field = value
                qualityPostDirty = true
            }
        }

    /** Filament Screen-Space Reflections toggle (requires Dynamic Sky IBL). */
    @Volatile override var ssrEnabled: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                qualityPostDirty = true
            }
        }

    /** Explicit pinned base graphics preset tier (`0..6`) anchoring internal shader knobs. */
    @Volatile override var basePresetLevel: Int = RenderSettingBounds.DEFAULT_BASE_PRESET_LEVEL
        set(value) {
            val clamped = RenderSettingBounds.clampBasePresetLevel(value)
            if (field != clamped) {
                field = clamped
                qualityPostDirty = true
            }
        }

    /** Hardware anisotropic filtering level (`0f`, `2f`, `4f`, `8f`). */
    @Volatile override var anisotropyLevel: Float = RenderSettingBounds.DEFAULT_ANISOTROPY_LEVEL
        set(value) {
            val clamped = RenderSettingBounds.clampAnisotropyLevel(value)
            if (field != clamped) {
                field = clamped
                qualityPostDirty = true
            }
        }

    /** Slope-gated triplanar cliff projection on PBR terrain. */
    @Volatile override var terrainTriplanarEnabled: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                qualityPostDirty = true
            }
        }

    /** Volumetric cloud self-shadowing and cirrus parallax deck. */
    @Volatile override var volumetricCloudsEnabled: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                qualityPostDirty = true
            }
        }

    /** Percentage-Closer Soft Shadows (PCSS) filtering. */
    @Volatile override var softShadowPcssEnabled: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                qualityPostDirty = true
            }
        }

    /** Explicit effects budget tier controlling local light, particle, and weather drop ceilings. */
    @Volatile override var effectsBudgetTier: EffectsBudgetTier = EffectsBudgetTier.DEFAULT

    /** Whether glTF 2.0 PBR materials and PBR terrain layers are active (auto-disabled on Vulkan < 1.2). */
    @Volatile override var pbrMaterialsEnabled: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                forceSync = true
            }
        }

    internal var lastPbrMaterialsEnabled: Boolean = true

    /** Whether glTF 2.0 PBR materials are auto-disabled due to a Vulkan driver below 1.2. */
    @Volatile override var pbrAutoDisabledForVulkan: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                forceSync = true
            }
        }

    internal var lastPbrAutoDisabledForVulkan: Boolean = false

    @Volatile override var avatarLodFactor: Float = RenderSettingBounds.DEFAULT_AVATAR_LOD_FACTOR
        set(value) {
            val clamped = RenderSettingBounds.clampAvatarLodFactor(value)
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

    internal var lastAvatarPbrMaterialsMode: AvatarPbrMaterialsMode = AvatarPbrMaterialsMode.DEFAULT

    @Volatile override var avatarDrawDistanceMeters: Float = RenderSettingBounds.DEFAULT_AVATAR_DRAW_DISTANCE_METERS
        set(value) {
            val clamped = RenderSettingBounds.clampAvatarDrawDistance(value)
            if (field != clamped) {
                field = clamped
                forceSync = true
            }
        }

    @Volatile override var maxAttachmentsPerAvatar: Int = RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO
        set(value) {
            val clamped = RenderSettingBounds.clampMaxAttachmentsPerAvatar(value)
            if (field != clamped) {
                field = clamped
                forceSync = true
            }
        }

    internal fun effectivePbrMaterialsEnabled(): Boolean = pbrMaterialsEnabled && deviceTier != DeviceTier.CONSTRAINED

    @Volatile override var renderAttachedLights: Boolean = RenderSettingBounds.DEFAULT_RENDER_ATTACHED_LIGHTS
        set(value) {
            if (field != value) {
                field = value
                forceSync = true
            }
        }

    @Volatile override var maxLocalLights: Int = RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO
        set(value) {
            val clamped = RenderSettingBounds.clampMaxLocalLights(value)
            if (field != clamped) {
                field = clamped
                forceSync = true
            }
        }

    /**
     * Interior bounce-light level (Afterlight study; core/scene/InteriorLight.kt).
     * Preset-driven: 0 through Mid, 1 Mid-High/High, 2 High-Ultra/Ultra.
     * Applied to Lighting.ambient on the ~1/s environment cadence.
     */
    @Volatile override var bounceLightLevel: Int = BOUNCE_LIGHT_DEFAULT

    /**
     * Adaptive exposure + filmic tonemap (Afterlight study). Preset-driven
     * from Mid-High; feeds ColorGrading exposure in [syncGlow].
     */
    @Volatile override var adaptiveExposureEnabled: Boolean = ADAPTIVE_EXPOSURE_DEFAULT

    /** Aurora-Viewer shader, god-ray, aurora sky, fog, bloom, and progressive streaming config. */
    @Volatile override var auroraSettings: AuroraRenderSettings = AuroraRenderSettings.DEFAULT

    /** Aurora dynamic weather precipitation & lightning settings. */
    @Volatile override var weatherSettings: WeatherSettings = WeatherSettings.DEFAULT

    /** Filament cinematic color grading, Depth of Field, look filter, and studio backdrop settings. */
    @Volatile override var cinematicLook: CinematicLookSettings = CinematicLookSettings.DEFAULT
        set(value) {
            if (field != value) {
                val isoChanged = field.isolateSelfOnly != value.isolateSelfOnly ||
                    field.studioBackdrop.isTransparentPassthrough != value.studioBackdrop.isTransparentPassthrough
                field = value
                if (isoChanged) forceSync = true
            }
        }

    /** Ephemeral live A/B comparison state (press-and-hold bypass, split-wipe, pinned reference A). */
    @Volatile override var cinematicLookComparison: CinematicLookComparisonState = CinematicLookComparisonState.DEFAULT

    /** Black Dragon–inspired local Avatar Poser overrides. */
    @Volatile override var avatarPoseState: AvatarPoseState = AvatarPoseState.INACTIVE
        set(value) {
            if (field != value) {
                field = value
                avatarRenderer.selfPoserOverrides = AvatarPoser.toQuaternionMap(value)
                avatarRenderer.selfPoserPositionOverrides = AvatarPoser.toPositionOffsetMap(value)
            }
        }

    /** Local-only multi-avatar poser bone and spatial alignment overrides. */
    @Volatile override var multiAvatarPoseState: MultiAvatarPoseState = MultiAvatarPoseState.EMPTY
        set(value) {
            if (field != value) {
                val offsetsChanged = field.spatialOffsets != value.spatialOffsets
                field = value
                avatarRenderer.avatarPoserOverrides = value.toQuaternionOverrideMap()
                avatarRenderer.avatarPoserPositionOverrides = value.toPositionOverrideMap()
                avatarRenderer.avatarSpatialOffsets = value.toSpatialOffsetMap()
                if (offsetsChanged) forceSync = true
            }
        }

    /** Ephemeral live camera facial overrides for the local avatar (never mutates [avatarPoseState]). */
    @Volatile override var selfLiveFaceOverrides: app.linkpoint.core.scene.LiveFacialOverride =
        app.linkpoint.core.scene.LiveFacialOverride.EMPTY
        set(value) {
            if (freezeFrameEnabled) return
            if (field != value) {
                field = value
                avatarRenderer.selfLiveFaceOverrides = value
            }
        }

    /** Ephemeral per-avatar voice lip-sync overrides keyed by resident UUID. */
    @Volatile override var voiceLipSyncOverrides: Map<UUID, app.linkpoint.core.scene.LiveFacialOverride> = emptyMap()
        set(value) {
            if (freezeFrameEnabled) return
            if (field != value) {
                field = value
                avatarRenderer.voiceLipSyncOverrides = value
            }
        }

    override fun resetAvatarSkeleton(ownAvatarId: UUID?) {
        avatarPoseState = AvatarPoseState.INACTIVE
        multiAvatarPoseState = if (ownAvatarId == null) {
            MultiAvatarPoseState.EMPTY
        } else {
            multiAvatarPoseState.copy(
                poses = multiAvatarPoseState.poses - ownAvatarId - AvatarPoser.LOCAL_SELF_PLACEHOLDER_ID,
                spatialOffsets = multiAvatarPoseState.spatialOffsets - ownAvatarId - AvatarPoser.LOCAL_SELF_PLACEHOLDER_ID,
            )
        }
        avatarRenderer.resetAvatarSkeleton(ownAvatarId)
        forceSync = true
    }

    @Volatile override var latestWeatherFrame: WeatherFrame = WeatherFrame.CLEAR
        internal set

    @Volatile internal var dynamicResDirty: Boolean = true

    /** Live configurable draw distance in meters (Settings → Graphics). */
    @Volatile override var drawDistanceMeters: Float = WorldRenderOptimization.DEFAULT_DRAW_DISTANCE_METERS
        set(value) {
            val clamped = WorldRenderOptimization.clampDrawDistance(value)
            if (field != clamped) {
                field = clamped
                dynamicResDirty = true
                sunShadowsDirty = true
                forceSync = true
            }
        }

    /** Live configurable max drawn object budget (Settings → Graphics). */
    @Volatile override var maxDrawnObjects: Int = WorldRenderOptimization.DEFAULT_DRAWN_OBJECTS
        set(value) {
            val clamped = WorldRenderOptimization.clampMaxObjects(value)
            if (field != clamped) {
                field = clamped
                dynamicResDirty = true
                forceSync = true
            }
        }

    /** Hardware-timed Filament dynamic resolution scaling (reduces GPU fill-rate under load). */
    @Volatile override var dynamicResolutionEnabled: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                dynamicResDirty = true
            }
        }

    /** Battery Saver mode: caps 3D render resolution (50%–72%) and frame rate to 30 FPS. */
    @Volatile override var batterySaverEnabled: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                displayPowerMonitor.updateAppBatterySaver(value)
                dynamicResDirty = true
                qualityPostDirty = true
                vsyncDirty = true
                val _ = framePacing.resetOnLifecycleTransition(resetRenderedTimestamp = true, resetLoadState = false)
            }
        }

    /** Picture-in-Picture mode: caps 3D render resolution to 0.65x, caps frame rate to 30 FPS, and pauses HUD overlays. */
    @Volatile override var pictureInPictureMode: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                displayPowerMonitor.updatePictureInPictureMode(value)
                dynamicResDirty = true
                vsyncDirty = true
                val _ = framePacing.resetOnLifecycleTransition(resetRenderedTimestamp = true, resetLoadState = false)
                forceSync = true
            }
        }

    /** V-Sync & frame pacing policy (`Adaptive`, `Strict`, `Low Latency`). */
    @Volatile override var vsyncMode: VSyncMode = VSyncMode.DEFAULT
        set(value) {
            if (field != value) {
                field = value
                if (framePacing.resetOnLifecycleTransition(resetRenderedTimestamp = true, resetLoadState = true)) {
                    sunShadowsDirty = true
                    qualityPostDirty = true
                }
                vsyncDirty = true
            }
        }

    /** User-selected frame-rate ceiling (`Auto`, `24`, `30`, `45`, `60` FPS). */
    @Volatile override var frameRateCap: FrameRateCap = FrameRateCap.DEFAULT
        set(value) {
            if (field != value) {
                field = value
                vsyncDirty = true
                val _ = framePacing.resetOnLifecycleTransition(resetRenderedTimestamp = true, resetLoadState = false)
            }
        }

    /** User-selected governor degradation priority (`Balanced`, `Protect avatars`, `Protect world`). */
    @Volatile override var governorDegradationPriority: app.linkpoint.core.scene.GovernorDegradationPriority =
        app.linkpoint.core.scene.GovernorDegradationPriority.DEFAULT
        set(value) {
            if (field != value) {
                field = value
                val _ = framePacing.updateDegradationPriority(value)
                forceSync = true
            }
        }

    /** Tactile haptic feedback flag synchronized from Settings → Controls & Input. */
    @Volatile override var hapticsEnabled: Boolean = true

    /** Predictive frustum mipmap preloading toggle synchronized from Settings → Graphics. */
    @Volatile override var predictiveTexturePreloadingEnabled: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                predictivePreloader.enabled = value
                if (!value) {
                    predictivePreloadCoordinator.clearAll()
                }
            }
        }

    internal val predictivePreloadCoordinator = createPredictivePreloadCoordinator()

    // ---- HUD state (multi-HUD anchored compositor; rendered by [hudRenderer]) ---------------
    internal val hudRenderer = createHudRenderer()

    internal fun canShowHuds(): Boolean = hudControls.canShowHud()

    internal val hudStateRevision: Long get() = hudControls.hudStateRevision

    internal fun notifyHudVirtualNodesChanged() {
        attachedSurface?.invalidateVirtualNodes()
    }

    /**
     * Worn-HUD discovery: our own avatar's children whose attachment point is a HUD point,
     * minus the ones whose name starts with '#' (the worn-but-hidden convention). All newly
     * worn non-hidden HUDs auto-display at their AttachmentPoint anchors, and detached HUDs
     * are removed from the visible set automatically.
     */
    internal fun updateWornHuds() = hudControls.updateWornHuds(ownLocalId)

    internal val displayPowerMonitor = DevicePowerDisplayMonitor(context)

    internal val appliedThermalTier: ThermalHeadroomTier get() = framePacing.appliedThermalTier
    internal val effectiveBatterySaver: Boolean get() = framePacing.effectiveBatterySaver
    internal var appliedPostFxCapped: Boolean = false
    internal var appliedCubemapCaptureActive: Boolean = false
    internal var lastBudgetAllowSecondaryMaps: Boolean = true
    internal var lastBudgetAllowAvatarSecondaryMaps: Boolean = true
    internal var sunShadowsDirty: Boolean = false

    internal val pendingHdrCapture = AtomicReference<PendingHdrCaptureRequest?>(null)
    internal val inFlightHdrResources = HdrCaptureResourceTracker<HdrCaptureGpuResources>()
    internal val pendingHiResSnapshotCapture = AtomicReference<PendingHiResSnapshotRequest?>(null)
    internal val inFlightOffscreenSnapshotResources = HdrCaptureResourceTracker<OffscreenSnapshotGpuResources>()
    internal var cachedRgba16fRenderable: Boolean? = null

    /** True when the live viewport color grading is currently outputting Display P3. */
    override val isDisplayP3OutputActive: Boolean
        get() = appliedColorGradingProfile?.outputColorSpace == DisplayOutputColorSpace.DISPLAY_P3

    override fun isHdrSnapshotEligible(
        batterySaverActive: Boolean,
        thermalProtectionActive: Boolean,
    ): Boolean = hudDelegate.isHdrSnapshotEligible(batterySaverActive, thermalProtectionActive)
    override suspend fun captureHdrLinearFrame(
        maxEdgePx: Int,
        timeoutMs: Long,
    ): HdrLinearFrame? = hudDelegate.captureHdrLinearFrame(maxEdgePx, timeoutMs)

    override fun isOffscreenSnapshotEligible(
        batterySaverActive: Boolean,
        thermalProtectionActive: Boolean,
    ): Boolean = hudDelegate.isOffscreenSnapshotEligible(batterySaverActive, thermalProtectionActive)

    override fun resolveMaxOffscreenSnapshotDimensionPx(): Int = hudDelegate.resolveMaxOffscreenSnapshotDimensionPx()

    override suspend fun captureOffscreenSnapshotBitmap(
        width: Int,
        height: Int,
        preferredColorSpace: android.graphics.ColorSpace?,
        timeoutMs: Long,
    ): android.graphics.Bitmap? = hudDelegate.captureOffscreenSnapshotBitmap(
        width = width,
        height = height,
        preferredColorSpace = preferredColorSpace,
        timeoutMs = timeoutMs,
    )

    internal val currentVSyncDecision: VSyncDecision get() = framePacing.currentVSyncDecision
    internal val surfaceFrameRateApplier = SharedSurfaceFrameRateApplier()

    internal var lastStructuralVersion = -1L
    internal var lastMaterialCompletionVersion = -1L
    internal var lastLegacyMaterialCompletionVersion = -1L
    internal var lastSync = 0L
    internal var lastFrame = 0L
    internal var frames = 0
    internal var fpsClock = 0L

    @Volatile override var stats = WorldStats(engineLabel = activeFilamentApi.engineLabel)
        internal set

    internal var aspect = 1.0

    internal val sharedTexturePooledListener: (UUID, app.linkpoint.viewer.world.shared.SharedTextureEntry) -> Unit = { id, _ ->
        if (!destroyed && sharedPool.textureStreamer.isVisibleTrack(id)) {
            forceSync = true
        }
    }

    init {
        projectedLabels.renderMetadataStringsProvider = {
            app.linkpoint.viewer.world.shared.RenderMetadataOverlayStrings.fromContext(context)
        }
        initializeWorldRenderer()
    }

    // ---- surface and frame loop ---------------------------------------------------------------

    override fun attach(sv: WorldSurfaceView) = frameLoopDelegate.attach(sv)
    override val supportsExternalPresentationDisplay: Boolean = true

    override val supportsCameraPassthrough: Boolean
        get() = postProcessingSupported

    override val supportsArCorePassthrough: Boolean
        get() = arCorePassthroughSupported

    @Volatile override var onCameraPassthroughRecenter: (() -> Unit)? = null

    @Volatile override var onArCoreTrackingStatusChanged: ((ArCoreTrackingStatus) -> Unit)? = null

    @Volatile override var onArCoreSessionError: ((String) -> Unit)? = null

    internal val arCoreState = WorldRendererArCoreState()

    override fun setArCorePassthroughConfig(
        enabled: Boolean,
        liveLightMatchEnabled: Boolean,
    ) = frameLoopDelegate.setArCorePassthroughConfig(enabled, liveLightMatchEnabled)
    override fun resetArCoreAnchor() {
        arCoreResetAnchorRequested = true
    }

    @Volatile override var externalDisplayOnlyMode: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                val targetDisplay = if (value) {
                    externalDisplay ?: externalSurfaceView?.display ?: attachedSurface?.display
                } else {
                    attachedSurface?.display
                }
                displayPowerMonitor.updateDisplay(targetDisplay)
                surfaceFrameRateApplier.reset()
                externalDisplayMirrorPacer.reset()
                vsyncDirty = true
                lastAppliedFov = -1.0
                sunShadowsDirty = true
                lastEnv = 0L
            }
        }

    @Volatile override var showWornHudsOnExternalDisplay: Boolean = false

    @Volatile internal var externalSurfaceView: SurfaceView? = null

    @Volatile internal var externalDisplay: Display? = null

    @Volatile internal var externalViewportWidth: Int = 0

    @Volatile internal var externalViewportHeight: Int = 0

    @Volatile internal var onExternalSurfaceReadyChanged: ((ready: Boolean, widthPx: Int, heightPx: Int) -> Unit)? = null

    override fun attachExternalDisplay(
        surfaceView: SurfaceView,
        display: Display?,
        onSurfaceReadyChanged: ((ready: Boolean, widthPx: Int, heightPx: Int) -> Unit)?,
    ) = frameLoopDelegate.attachExternalDisplay(surfaceView, display, onSurfaceReadyChanged)
    override fun detachExternalDisplay() = frameLoopDelegate.detachExternalDisplay()
    override fun stop() = frameLoopDelegate.stop()

    @Volatile var teardownAbandoned: Boolean = false
        internal set

    @Volatile var renderedFrameCount: Long = 0L
        internal set

    @Volatile var skippedBeginFrameCount: Long = 0L
        internal set

    @Volatile var consecutiveSkippedBeginFrames: Long = 0L
        internal set

    internal val beginFrameBackoff = FilamentBeginFrameBackoff()

    internal val externalDisplayMirrorPacer = ExternalDisplayMirrorPacer()

    internal val skipFrameStats = FilamentSkipFrameStatsTracker()

    internal var pendingTrimReclaimMemorySkipFrame = false

    override fun surfaceCreated(holder: SurfaceHolder) = frameLoopDelegate.surfaceCreated(holder)
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = frameLoopDelegate.surfaceChanged(holder, format, width, height)
    override fun surfaceDestroyed(holder: SurfaceHolder) = frameLoopDelegate.surfaceDestroyed(holder)

    @SuppressLint("UseKtx")
    override fun doFrame(frameTimeNanos: Long) = frameLoopDelegate.doFrame(frameTimeNanos)
    // ---- per-frame update ---------------------------------------------------------------------

    internal val externalSurfaceCallback: SurfaceHolder.Callback = createExternalSurfaceCallback()

    internal var lastAvatarEyeHeight: Float = AvatarRig.eyeOffsetZ(AvatarRig.REST_HEIGHT)

    /** Cast a picking ray from screen pixel coordinates ([xPx], [yPx]) against the region heightmap. */
    fun pickTerrainAtScreen(xPx: Float, yPx: Float, widthPx: Int = viewportWidth, heightPx: Int = viewportHeight): Vec3? = viewportPicker.pickTerrainAtScreen(xPx, yPx, widthPx, heightPx)

    override fun pickTerrainAtScreen(xPx: Float, yPx: Float): Vec3? = pickTerrainAtScreen(xPx, yPx, viewportWidth, viewportHeight)

    /** Cast a picking ray straight through the center reticle (Mouselook / Gamepad interact). */
    override fun pickCenter(): PickHit? = viewportPicker.pickCenter(viewportWidth, viewportHeight, aspect.toFloat())

    /** Cast a diagnostic ray through the active reticle center and deliver hits to [onDiagnosticPick]. */
    override fun pickDiagnosticCenter(): Boolean = viewportPicker.pickDiagnosticCenter(attachedSurface)

    /** Current world eye position (used by 360-degree panorama cubemap capture). */
    override fun currentEyePosition(): Vec3 = lastCameraPose.eye

    internal var lastSyncedMouselook: Boolean = false
    internal var rlvaMaxAvatarDistanceMeters: Float? = null
    internal var rlvaCameraTextureOverride: app.linkpoint.core.tools.RlvaCameraTextureOverride? = null

    @Volatile internal var nearbyInteractiveTargets: List<VirtualAccessibilityTarget> = emptyList()
    internal var lastA11yTargetsSyncNs: Long = 0L

    /** `RenderVolumeLODFactor` (viewer default 1.0, wired from Settings → Graphics). */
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

    /** `RenderAvatarPhysicsLODFactor` (0f..1f, wired from Settings → Graphics → Mesh & Avatars). */
    override var avatarPhysicsDetail: Float
        get() = avatarRenderer.avatarPhysicsDetail
        set(value) {
            avatarRenderer.avatarPhysicsDetail = value
        }

    /** User-configured non-impostor avatar cap (`-1` = Auto, `0` = Unlimited, `1..65` = numeric cap). */
    @Volatile
    override var maxNonImpostorAvatars: Int = RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO
        set(value) {
            val clamped = RenderSettingBounds.clampMaxNonImpostorAvatars(value)
            if (field != clamped) {
                field = clamped
                forceSync = true
            }
        }

    // ---- environment (sky, water, light) ------------------------------------------------------

    internal var lastEnv = 0L
    internal var lastSyncedDynamicSkyIbl: Boolean? = null

    // ---- 3D render diagnostics & tap-to-inspect ------------------------------------------------

    override fun isCameraPassthroughActiveForTouch(): Boolean = isFilamentCameraPassthroughActiveForTouch()

    override fun onCameraPassthroughDrag(panDx: Float, panDy: Float, viewHeight: Int) = handleFilamentPassthroughDrag(panDx, panDy, viewHeight)

    override fun onCameraPassthroughPinch(pinchRatio: Float) = handleFilamentPassthroughPinch(pinchRatio)

    override fun onCameraPassthroughRecenterTap() = handleFilamentPassthroughRecenterTap()

    override fun onCameraPassthroughTap(x: Float, y: Float) = handleFilamentPassthroughTap(x, y)

    override fun onStartResetBackendPacer() {
        externalDisplayMirrorPacer.reset()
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

    override fun isAvatarJellyDolled(localId: Long): Boolean = avatarRenderer.isJellyDolled(localId)

    override fun collectVirtualAccessibilityNodes(viewWidth: Int, viewHeight: Int): List<VirtualWorldNode> = buildVirtualAccessibilityNodes(viewWidth, viewHeight)

    override fun onDrainPendingTrimWhenStopped() = drainPendingTrim(fromStoppedHandler = true)

    override fun computeResidencyGpuMemoryBreakdown(
        out: app.linkpoint.viewer.world.shared.GpuMemoryBreakdown,
    ): app.linkpoint.viewer.world.shared.GpuMemoryBreakdown = computeGpuMemoryBreakdown(
        out = out,
        includeShadowAndPassBuffers = false,
    )

    override fun currentDrawnObjectCount(): Int = drawn.size

    override fun applyResolvedBudgetOnRenderThread(budget: MemoryBudgetProfile) = diagnosticsDelegate.applyResolvedBudgetOnRenderThread(budget)

    override fun evictTextures(ids: Collection<UUID>) = diagnosticsDelegate.evictTextures(ids)
    override fun evictLocalTextures() = diagnosticsDelegate.evictLocalTextures()
    override fun evictMeshes(ids: Collection<UUID>) = diagnosticsDelegate.evictMeshes(ids)
    override fun evictLocalMeshes() = diagnosticsDelegate.evictLocalMeshes()
    internal fun onRegionChangedBeforeSync(regionHandle: Long): Boolean = diagnosticsDelegate.onRegionChangedBeforeSync(regionHandle)
    override fun captureSceneDiagnostics(
        includeMeshIntegrityCheck: Boolean,
        includeAllRegionObjects: Boolean,
    ): SceneDiagnosticsSnapshot = MainThreadMarshal.runOnMainThreadBounded(
        mainHandler = mainHandler,
        operationName = "WorldRenderer.captureSceneDiagnostics",
    ) {
        diagnosticsDelegate.captureSceneDiagnostics(includeMeshIntegrityCheck, includeAllRegionObjects)
    }

    @androidx.annotation.VisibleForTesting
    fun setThermalOverrideForTesting(override: DevicePowerDisplayMonitor.ThermalSensorOverride?) = diagnosticsDelegate.setThermalOverrideForTesting(override)
    internal fun ensureStereoRefractionPasses(): Pair<RefractionPass, RefractionPass> = ensureStereoRefractionPassesImpl()

    internal fun facesFor(o: SimObject, distance: Float, lodOverride: String? = null): List<GpuFace>? = facesForInternal(o, distance, lodOverride, enqueueOnMiss = true)

    // ---- teardown ------------------------------------------------------------------------------

    override fun destroy() = destroyWorldRenderer()

    internal companion object {
        const val STOPPED_TRIM_FLUSH_TIMEOUT_NS: Long = WORLD_STOPPED_TRIM_FLUSH_TIMEOUT_NS
        const val DESTROY_FLUSH_TIMEOUT_NS: Long = WORLD_DESTROY_FLUSH_TIMEOUT_NS
        const val AVATAR_SKIN_DISTANCE = WORLD_AVATAR_SKIN_DISTANCE
        const val AVATAR_GPU_SKIN_DISTANCE = WORLD_AVATAR_GPU_SKIN_DISTANCE
        const val AVATAR_ATTACHMENT_MIN_RADIUS = 0.85f
        const val MAX_CREATE_PER_SYNC = 40

        /** Long-edge surface cap on software OpenGL ES; see surfaceChanged. */
        const val SOFTWARE_GL_MAX_SURFACE_DIMENSION = 480
        const val MAX_PREDICTIVE_WARM_QUEUE = 48
        const val PREDICTIVE_PRELOAD_SCHEDULE_INTERVAL_NS = 100_000_000L
        const val MAX_VIRTUAL_SCENE_NODES = 20
        const val MAX_A11Y_SCENE_DISTANCE = 64f
        const val A11Y_SYNC_INTERVAL_NS = 1_000_000_000L

        /** Background headless SwapChain warmup interval (~2 Hz) when the 3D surface is off-screen. */
        const val BACKGROUND_WARMUP_INTERVAL_NS = 500_000_000L

        /** Periodic reclamation sweep interval for retired MaterialInstances no longer bound to any entity. */
        const val RETIRED_RECLAIM_INTERVAL_NS = 5_000_000_000L
        const val RETIRED_RECLAIM_THRESHOLD = 16
        const val MAX_PRIM_CACHE_ENTRIES = BoundedGpuGeometryCache.DEFAULT_MAX_PRIM_ENTRIES
        const val MAX_PRIM_CACHE_BYTES = BoundedGpuGeometryCache.DEFAULT_MAX_PRIM_BYTES
        const val MAX_MESH_CACHE_ENTRIES = BoundedGpuGeometryCache.DEFAULT_MAX_MESH_ENTRIES
        const val MAX_MESH_CACHE_BYTES = BoundedGpuGeometryCache.DEFAULT_MAX_MESH_BYTES
        const val MAX_SCULPT_CACHE_ENTRIES = BoundedGpuGeometryCache.DEFAULT_MAX_SCULPT_ENTRIES
        const val MAX_SCULPT_CACHE_BYTES = BoundedGpuGeometryCache.DEFAULT_MAX_SCULPT_BYTES
        internal const val MAX_READY_FLEX_GEOMETRY_ENTRIES = 16
        internal const val MAX_READY_FLEX_GEOMETRY_BYTES = 4L * 1024L * 1024L
        const val FLAG_OBJECT_SCRIPTED = 0x00000004L

        /** Short single-tap max duration (ms) for 3D viewport & HUD tap detection. */
        const val TAP_MAX_MS = ViewportTapDetector.DEFAULT_TAP_MAX_DURATION_MS

        /** HUD scale bounds (aligned with GLES and [MultiHudState.DEFAULT_HUD_SCALE_MAX]). */
        const val HUD_SCALE_MIN = 0.4f
        const val HUD_SCALE_MAX = MultiHudState.DEFAULT_HUD_SCALE_MAX

        /** HUD pan clamp, in view units — generous, but keeps the HUD recoverable. */
        const val HUD_OFFSET_MAX = 1.5f

        /** Normalized (non-physical) sun intensity for the directional light (design §6). */
        const val SUN_INTENSITY = 3.0f

        /** Camera near/far planes (design §6, E-7: the near plane is also the sun-split near input). */
        const val CAMERA_NEAR = 0.1f

        /** Number of sync ticks to preserve GPU buffers of occluded entities via setDrawnSceneHidden before evicting. */
        internal const val OCCLUSION_BUFFER_RETENTION_FRAMES = 120
        const val CAMERA_FAR = 1100f
        val WHITE_APPEARANCE = WorldRendererFallbackAppearances.WHITE_APPEARANCE
        val INVISIBLE_APPEARANCE = WorldRendererFallbackAppearances.INVISIBLE_APPEARANCE
        val HIGHLIGHT_TRANSPARENT_APPEARANCE = WorldRendererFallbackAppearances.HIGHLIGHT_TRANSPARENT_APPEARANCE
        val AVATAR_HEAD_FALLBACK = WorldRendererFallbackAppearances.AVATAR_HEAD_FALLBACK
        val AVATAR_SILHOUETTE_FALLBACK = WorldRendererFallbackAppearances.AVATAR_SILHOUETTE_FALLBACK
        val AVATAR_UPPER_FALLBACK = WorldRendererFallbackAppearances.AVATAR_UPPER_FALLBACK
        val AVATAR_LOWER_FALLBACK = WorldRendererFallbackAppearances.AVATAR_LOWER_FALLBACK
        val AVATAR_EYES_FALLBACK = WorldRendererFallbackAppearances.AVATAR_EYES_FALLBACK
        val AVATAR_SKIN_PBR = LitMaterial.AVATAR_SKIN_PBR
        val LEGACY_PRIM_PBR = LitMaterial.LEGACY_PRIM_PBR
    }
}
