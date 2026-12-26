package app.linkpoint.viewer.world.gles

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.view.Choreographer
import android.view.Surface
import android.view.SurfaceHolder
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.diagnostics.DiagnosticPickHit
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
import app.linkpoint.core.parcel.BanLineMode
import app.linkpoint.core.scene.AdaptiveExposure
import app.linkpoint.core.scene.AnimFetcher
import app.linkpoint.core.scene.AssetBlacklistSnapshot
import app.linkpoint.core.scene.AvatarComplexity
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarPose
import app.linkpoint.core.scene.AvatarPoseState
import app.linkpoint.core.scene.AvatarPoser
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.BounceLight
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CategoryBeaconCollector
import app.linkpoint.core.scene.CinematicLookComparisonState
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.FoliageMeshGenerator
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.GriefGuardCoordinator
import app.linkpoint.core.scene.LegacyMaterialFetcher
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.LocalReflectionProbeAmbiance
import app.linkpoint.core.scene.MaterialFetcher
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.MeshSkinner
import app.linkpoint.core.scene.MouselookSelfVisibilitySnapshot
import app.linkpoint.core.scene.ParticleBatchSet
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.PredictiveTexturePreloader
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Sculpt
import app.linkpoint.core.scene.SculptFetcher
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.BoundedGpuGeometryCache
import app.linkpoint.viewer.world.DevicePowerDisplayMonitor
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.GlesRiggedMeshCacheKey
import app.linkpoint.viewer.world.HudLayoutTransform
import app.linkpoint.viewer.world.HudOption
import app.linkpoint.viewer.world.Lighting
import app.linkpoint.viewer.world.LocalBoxProbeBindingLogic
import app.linkpoint.viewer.world.MultiHudState
import app.linkpoint.viewer.world.PendingBudgetSignal
import app.linkpoint.viewer.world.PendingDeviceTierSignal
import app.linkpoint.viewer.world.PendingGpuCacheFlushSignal
import app.linkpoint.viewer.world.PendingTrimSignal
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.RenderPerformanceHintController
import app.linkpoint.viewer.world.RenderThreadTrimDispatcher
import app.linkpoint.viewer.world.SurfaceCallbackPolicy
import app.linkpoint.viewer.world.ThermalHeadroomTier
import app.linkpoint.viewer.world.VSyncDecision
import app.linkpoint.viewer.world.VSyncMode
import app.linkpoint.viewer.world.ViewportHoverTarget
import app.linkpoint.viewer.world.ViewportTouchController
import app.linkpoint.viewer.world.WorldRenderEngine
import app.linkpoint.viewer.world.WorldRenderOptimization
import app.linkpoint.viewer.world.WorldStats
import app.linkpoint.viewer.world.WorldSurfaceView
import app.linkpoint.viewer.world.recomputeMemoryBudgetForDeviceTier
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.BackgroundFramePrepWorker
import app.linkpoint.viewer.world.shared.CubemapCaptureCoordinator
import app.linkpoint.viewer.world.shared.FlexiScratchBuffers
import app.linkpoint.viewer.world.shared.FramePacingTelemetry
import app.linkpoint.viewer.world.shared.FreezeFrameClock
import app.linkpoint.viewer.world.shared.GizmoHandleId
import app.linkpoint.viewer.world.shared.MainThreadMarshal
import app.linkpoint.viewer.world.shared.ProjectedGizmoState
import app.linkpoint.viewer.world.shared.ProjectedLookAtCrosshair
import app.linkpoint.viewer.world.shared.ProjectedScriptErrorBadge
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedAvatarRevealCoordinator
import app.linkpoint.viewer.world.shared.SharedFlexiblePrimPolicy
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import app.linkpoint.viewer.world.shared.SharedGeometryKey
import app.linkpoint.viewer.world.shared.SharedHudControlCoordinator
import app.linkpoint.viewer.world.shared.SharedInWorldTouchGrabCoordinator
import app.linkpoint.viewer.world.shared.SharedParticleStepCoordinator
import app.linkpoint.viewer.world.shared.SharedPredictivePreloadCoordinator
import app.linkpoint.viewer.world.shared.SharedProjectedWorldLabelCoordinator
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SharedSceneCuller
import app.linkpoint.viewer.world.shared.SharedSurfaceFrameRateApplier
import app.linkpoint.viewer.world.shared.SharedViewportPickCoordinator
import app.linkpoint.viewer.world.shared.SharedWaterPrimSyncCache
import app.linkpoint.viewer.world.shared.SharedWorldPickingSupport
import app.linkpoint.viewer.world.shared.SplitSpecularPackCache
import app.linkpoint.viewer.world.shared.ThrottledPssSampler
import app.linkpoint.viewer.world.shared.ViewportGizmoCallbacks
import app.linkpoint.viewer.world.shared.ViewportGizmoConfig
import app.linkpoint.viewer.world.shared.ViewportGizmoController
import app.linkpoint.viewer.world.shared.WindowFrameMetricsBridge
import app.linkpoint.viewer.world.shouldAllowStereoPreviewForRenderer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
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
    internal val session: ViewerSession,
    internal val meshes: MeshFetcher,
    internal val textureFetcher: TextureFetcher,
    internal val sculpts: SculptFetcher,
    internal val materialFetcher: MaterialFetcher? = null,
    animFetcher: AnimFetcher? = null,
    internal val predictivePreloader: PredictiveTexturePreloader = PredictiveTexturePreloader(),
    internal val sharedPool: SharedRenderResourcePool = SharedRenderResourcePool(),
    internal val legacyMaterialFetcher: LegacyMaterialFetcher? = null,
    internal val memoryBudgetProfile: MemoryBudgetProfile = MemoryBudgetProfile.forAndroidContext(context),
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    internal val multiHudState: MultiHudState = MultiHudState(
        minScale = HUD_SCALE_MIN,
        maxScale = HUD_SCALE_MAX,
        maxOffset = HUD_OFFSET_MAX,
    ),
    internal val onHudStateMutated: (immediate: Boolean) -> Unit = {},
) : WorldRenderEngine,
    SurfaceHolder.Callback,
    Choreographer.FrameCallback {
    @Volatile
    internal var deviceTier: DeviceTier = deviceTier

    override val backend: RenderEngineBackend = RenderEngineBackend.OPENGL_ES

    internal val glContext = GlesContextManager()

    internal val legacyBumpCache = GlesLegacyBumpCache(stagingPool = sharedPool.textureStagingPool)
    internal val splitSpecularPackCache: SplitSpecularPackCache
        get() = sharedPool.splitSpecularPackCache
    internal val splitSpecularGpuCache = GlesSplitSpecularCache(
        maxEntries = memoryBudgetProfile.gpuSplitSpecularCacheEntries,
        maxBytes = memoryBudgetProfile.gpuSplitSpecularCacheBytes,
        stagingPool = sharedPool.textureStagingPool,
    )
    internal var softwareRendererCaps: GlesSoftwareRendererCapabilities = GlesSoftwareRendererCapabilities.HARDWARE_DEFAULT
    internal val useEs3Pipeline: Boolean
        get() = glContext.isEs3 && softwareRendererCaps.allowEs3ShaderPipeline
    internal var shaders: GlesShaderLibrary? = null
    internal val uniformBuffers = GlesUniformBuffers()
    internal val drawShadowState = GlesDrawShadowState()
    internal var textures: GlesTextureCache? = null
    internal var envPasses: GlesEnvironmentPasses? = null
    internal var skyIblManager: GlesSkyIblManager? = null
    internal var lastAppliedDynamicSkyIbl: Boolean? = null
    internal var lastAllowedDynamicSkyIblRebuild: Boolean? = null
    internal var enclosingLocalProbeObj: SimObject? = null
    internal val localProbeAmbiance = LocalReflectionProbeAmbiance()
    internal val localProbeCrossFade = GlesLocalProbeCrossFade()
    internal var localProbeCapturePass: GlesLocalProbeCapturePass? = null
    internal var planarMirrorPass: GlesPlanarMirrorPass? = null
    internal var activeLocalProbeTexId: Int = 0
    internal var activeLocalProbeUniforms: LocalBoxProbeBindingLogic.BoxProbeUniforms? = null
    internal val filteredOpaqueBatchScratch = GlesOpaqueBatchScratch<GlesMeshBuffer>()
    internal val sceneCullerScratch = SharedSceneCuller.Scratch()
    internal var offscreenReflectionPassActive: Boolean = false
    internal var lastFrameDtSeconds: Float = 0f
    internal var lastItemMirrorActive: Boolean = false
    internal val parcelOverlayRenderer = GlesParcelOverlayRenderer()
    internal val physicsOverlayRenderer = GlesPhysicsOverlayRenderer(session, meshes)

    @Volatile
    internal var pendingWireframeBufferEvict: Boolean = false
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
    internal val mainHandler = Handler(Looper.getMainLooper())
    internal val pendingTrim = PendingTrimSignal()
    internal val pendingBudget = PendingBudgetSignal()
    internal val pendingDeviceTier = PendingDeviceTierSignal()
    internal val pendingGpuCacheFlush = PendingGpuCacheFlushSignal()
    internal val trimDispatcher = RenderThreadTrimDispatcher(
        pendingTrim = pendingTrim,
        mainHandler = mainHandler,
        isStarted = { started },
        isDestroyed = { destroyed },
        onDrainStopped = { drainPendingTrimWhenStopped() },
    )
    internal val drawn = HashMap<Long, GlesDrawnObject>()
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
    internal val glesFlexiVertexUploader = GlesDynamicGeometryStepper.FlexiVertexUploader { buf, vertexCount, positions, normals, uvs, boundsMinMax ->
        val _ = GlesGeometryBuilder.updateStaticVertices(
            buffer = buf,
            vertexCount = vertexCount,
            positions = positions,
            normals = normals,
            uvs = uvs,
            outBoundsMinMax = boundsMinMax,
            scratchPool = sharedPool.geometryScratchPool,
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
    internal val pickingSupport = SharedWorldPickingSupport(
        session.scene,
        meshes,
        sculpts,
        sharedPool,
        lodFactorProvider = { lodFactor },
        animeshPoseProvider = { avatarTracker.animeshPoseFor(it) },
        avatarPoseProvider = { avatarTracker.poseFor(it) },
        heightmapProvider = { session.heightmap },
    )
    internal val particleStepCoordinator = SharedParticleStepCoordinator()
    internal val waterPrimRenderer = GlesWaterPrimRenderer(scratchPool = sharedPool.geometryScratchPool)
    internal val waterPrimSyncCache = SharedWaterPrimSyncCache(
        includeDisplacers = true,
        computeUnderwater = true,
    )
    internal val scratchWaterWallItems = ArrayList<GlesDrawItem<GlesMeshBuffer>>()
    internal var waterHiddenLocalIds: Set<Long> = emptySet()
    internal val activeLights = ArrayList<GlesLightUniform>()
    internal val activeProjectors = ArrayList<GlesActiveProjector>()
    internal val projectorUniformBuffers = GlesProjectorUniformBuffers()
    internal val _studioLightThermalCapActive = MutableStateFlow(false)
    override val studioLightThermalCapActive: StateFlow<Boolean> =
        _studioLightThermalCapActive.asStateFlow()
    internal val _liveDofFocusDistanceMeters = MutableStateFlow(CinematicLookSettings.DEFAULT.dofFocusDistanceMeters)
    override val liveDofFocusDistanceMeters: StateFlow<Float> =
        _liveDofFocusDistanceMeters.asStateFlow()
    internal var appliedDofFocusDistanceMeters: Float = Float.NaN

    // ---- Camera & settings contract ----
    override val cameraRig = CameraRig()
    override var yaw: Float
        get() = cameraRig.yaw
        set(v) {
            cameraRig.yaw = v
        }
    override var pitch: Float
        get() = cameraRig.pitch
        set(v) {
            cameraRig.pitch = v
        }
    override var distance: Float
        get() = cameraRig.distance
        set(v) {
            cameraRig.distance = v
        }
    override var fovDegrees: Float
        get() = cameraRig.fovDegrees
        set(v) {
            cameraRig.fovDegrees = CameraRig.clampFovDegrees(v)
        }

    @Volatile override var dynamicSkyIbl: Boolean = true

    @Volatile override var backgroundWarmupEnabled: Boolean = true

    @Volatile override var pocketModeEnabled: Boolean = false

    @Volatile override var shadowDetail: Int = 1

    @Volatile override var shadowResolutionScale: Float = 1f

    @Volatile override var glowOn: Boolean = true

    @Volatile override var bounceLightLevel: Int = 0

    @Volatile override var adaptiveExposureEnabled: Boolean = false

    @Volatile override var antiAliasingMode: app.linkpoint.viewer.world.AntiAliasingMode =
        app.linkpoint.viewer.world.AntiAliasingMode.DEFAULT

    @Volatile override var ssaoQuality: app.linkpoint.viewer.world.SsaoQuality =
        app.linkpoint.viewer.world.SsaoQuality.DEFAULT

    @Volatile override var ssrEnabled: Boolean = false

    @Volatile override var pbrMaterialsEnabled: Boolean = true

    @Volatile override var gpuSkinningEnabled: Boolean = true

    @Volatile override var stereoPreviewEnabled: Boolean = false

    @Volatile override var stereoHeadTrackingPaused: Boolean = false

    @Volatile internal var lastStereoEyes: Pair<CameraPose, CameraPose>? = null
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

    override var avatarPhysicsDetail: Float
        get() = avatarTracker.avatarPhysicsDetail
        set(value) {
            avatarTracker.avatarPhysicsDetail = value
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

    internal val cubemapCapture = CubemapCaptureCoordinator()
    internal var activeFrameCubemapToken: CubemapCaptureCoordinator.FrameToken = CubemapCaptureCoordinator.FrameToken.NONE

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
    override var onWorldPick: ((PickHit) -> Unit)? = null

    @Volatile override var buildModeSelectionActive: Boolean = false

    @Volatile override var buildPickCandidateFilter: ((SimObject, Vec3) -> Boolean)? = null

    @Volatile override var onBuildPickFilteredOut: ((PickHit) -> Unit)? = null

    @Volatile override var onStylusContextMenu: ((PickHit) -> Unit)? = null

    @Volatile override var doubleTapLandEnabled: Boolean = false

    @Volatile override var onWorldDoubleTap: ((Vec3) -> Unit)? = null

    @Volatile override var onWorldTerrainTap: ((Vec3) -> Unit)? = null
    internal var activeTouchController: ViewportTouchController? = null

    @Volatile
    internal var viewportTouchSuppressed: Boolean = false

    @Volatile
    internal var viewportHoverSuppressed: Boolean = false

    internal fun isViewportHoverSuppressed(): Boolean = viewportTouchSuppressed || viewportHoverSuppressed

    @Volatile override var onWorldSecondaryPick: ((PickHit) -> Unit)? = null

    internal val _hoveredWorldTarget = MutableStateFlow<ViewportHoverTarget?>(null)
    override val hoveredWorldTarget: StateFlow<ViewportHoverTarget?> = _hoveredWorldTarget.asStateFlow()

    @Volatile override var onHudMediaPick: ((PickHit) -> Unit)? = null

    @Volatile override var onHudClickAction: ((PickHit, Int) -> Unit)? = null

    @Volatile override var sharedMediaEnabled: Boolean = true

    @Volatile override var diagnosticPickMode: Boolean = false
    override var onDiagnosticPick: ((List<DiagnosticPickHit>) -> Unit)? = null

    @Volatile override var renderDebugFilter: RenderDebugFilter = RenderDebugFilter()

    @Volatile override var selectedLocalIds: Set<Long> = emptySet()
        set(value) {
            if (field != value) {
                field = if (value.isEmpty()) emptySet() else HashSet(value)
                bgPrepWorker.invalidate()
                forceSync = true
            }
        }

    internal val lastVisibleCandidateIds = HashSet<Long>()

    internal val projectedLabels = SharedProjectedWorldLabelCoordinator()
    override val projectedWorldLabels: StateFlow<List<ProjectedWorldLabel>> get() = projectedLabels.projectedWorldLabels
    override val projectedScriptErrorBadges: StateFlow<List<ProjectedScriptErrorBadge>> get() = projectedLabels.projectedScriptErrorBadges
    override val projectedLookAtCrosshairs: StateFlow<List<ProjectedLookAtCrosshair>> get() = projectedLabels.projectedLookAtCrosshairs

    @Volatile internal var lastSelfAvatarLocalId: Long? = null

    internal val gizmoController = ViewportGizmoController(
        scene = session.scene,
        ownLocalIdProvider = { lastSelfAvatarLocalId },
        avatarPoseProvider = { avatarTracker.poseFor(it) },
        heightmapProvider = { session.heightmap },
    )
    override val projectedGizmoState: StateFlow<ProjectedGizmoState> get() = gizmoController.gizmoState

    override fun configureGizmo(config: ViewportGizmoConfig) {
        gizmoController.configure(config)
    }

    override fun setGizmoCallbacks(callbacks: ViewportGizmoCallbacks?) {
        gizmoController.setCallbacks(callbacks)
    }

    override fun onGizmoStylusHover(action: Int, xPx: Float, yPx: Float): GizmoHandleId? = gizmoController.onStylusHover(action, xPx, yPx)

    override fun triggerTerrainReticleAction(sampleOverride: Boolean?): Boolean = gizmoController.triggerTerrainReticleAction(sampleOverride)

    override var showHoverTextLabels: Boolean
        get() = projectedLabels.showHoverTextLabels
        set(value) {
            projectedLabels.showHoverTextLabels = value
        }

    override var showAvatarNameplateLabels: Boolean
        get() = projectedLabels.showAvatarNameplateLabels
        set(value) {
            projectedLabels.showAvatarNameplateLabels = value
        }

    override var allowAvatarNameplateLabels: Boolean
        get() = projectedLabels.allowAvatarNameplateLabels
        set(value) {
            projectedLabels.allowAvatarNameplateLabels = value
        }

    override var showComplexityXRay: Boolean
        get() = projectedLabels.showComplexityXRay
        set(value) {
            projectedLabels.showComplexityXRay = value
        }

    override var showObjectBudgetXRay: Boolean
        get() = projectedLabels.showObjectBudgetXRay
        set(value) {
            projectedLabels.showObjectBudgetXRay = value
        }

    override var objectBudgetBadges: Map<Long, app.linkpoint.viewer.world.shared.ObjectBudgetBadgeData>
        get() = projectedLabels.objectBudgetBadges
        set(value) {
            projectedLabels.objectBudgetBadges = value
        }

    override fun residentBytesForTexture(id: UUID): Long? = textures?.residentBytesForTexture(id)

    override fun textureConsoleSnapshot(maxEntries: Int): TextureConsoleSnapshot = app.linkpoint.viewer.world.shared.buildTextureConsoleSnapshot(
        residentSnapshots = textures?.coordinator?.residentTextureSnapshots().orEmpty(),
        streamTracks = sharedPool.textureStreamer.streamTrackSnapshots(),
        maxEntries = maxEntries,
    )

    override var showLookAtCrosshairs: Boolean
        get() = projectedLabels.showLookAtCrosshairs
        set(value) {
            projectedLabels.showLookAtCrosshairs = value
        }

    override var showLookAtNames: Boolean
        get() = projectedLabels.showLookAtNames
        set(value) {
            projectedLabels.showLookAtNames = value
        }

    override var hideOwnLookAtCrosshair: Boolean
        get() = projectedLabels.hideOwnLookAtCrosshair
        set(value) {
            projectedLabels.hideOwnLookAtCrosshair = value
        }

    override var showLookAtLines: Boolean
        get() = projectedLabels.showLookAtLines
        set(value) {
            projectedLabels.showLookAtLines = value
        }

    override var showChatBubbleLabels: Boolean
        get() = projectedLabels.showChatBubbleLabels
        set(value) {
            projectedLabels.showChatBubbleLabels = value
        }

    override var allowChatBubbleLabels: Boolean
        get() = projectedLabels.allowChatBubbleLabels
        set(value) {
            projectedLabels.allowChatBubbleLabels = value
        }

    override var showObjectChatBubbleLabels: Boolean
        get() = projectedLabels.showObjectChatBubbleLabels
        set(value) {
            projectedLabels.showObjectChatBubbleLabels = value
        }

    override var chatBubbleOpacity: Float
        get() = projectedLabels.chatBubbleOpacity
        set(value) {
            projectedLabels.chatBubbleOpacity = value
        }

    override var chatBubbleFadeDurationMs: Long
        get() = projectedLabels.chatBubbleFadeDurationMs
        set(value) {
            projectedLabels.chatBubbleFadeDurationMs = value
        }

    override var showVoiceCaptionBubbles: Boolean
        get() = projectedLabels.showVoiceCaptionBubbles
        set(value) {
            projectedLabels.showVoiceCaptionBubbles = value
        }

    override var allowVoiceCaptionBubbles: Boolean
        get() = projectedLabels.allowVoiceCaptionBubbles
        set(value) {
            projectedLabels.allowVoiceCaptionBubbles = value
        }

    override var voiceCaptionInputs: Map<UUID, app.linkpoint.viewer.world.shared.ProjectedVoiceCaptionInput>
        get() = projectedLabels.voiceCaptionInputs
        set(value) {
            projectedLabels.voiceCaptionInputs = value
        }

    override var showSpatialPinLabels: Boolean
        get() = projectedLabels.showSpatialPinLabels
        set(value) {
            projectedLabels.showSpatialPinLabels = value
        }

    override var spatialPins: List<app.linkpoint.core.scene.SpatialPin>
        get() = projectedLabels.spatialPins
        set(value) {
            projectedLabels.spatialPins = value
        }

    @Volatile override var showPropertyLines: Boolean = false

    @Volatile override var showLandOwners: Boolean = false

    @Volatile override var banLineMode: BanLineMode = BanLineMode.HIDE

    @Volatile override var stats: WorldStats = WorldStats(engineLabel = "GLES 3.0")
        internal set

    @Volatile
    internal var _showHudsInMouselook: Boolean = false

    override var showHudsInMouselook: Boolean
        get() = _showHudsInMouselook
        set(value) {
            if (_showHudsInMouselook != value) {
                _showHudsInMouselook = value
                val _ = hudControls.syncHudVisibilityRestrictions()
            }
        }

    internal val hudControls = SharedHudControlCoordinator(
        session = session,
        multiHudState = multiHudState,
        isDestroyed = { destroyed },
        isStereoPreviewEnabled = { isEffectiveStereoPreviewActive() },
        isDiagnosticPickMode = { diagnosticPickMode },
        isHapticsEnabled = { hapticsEnabled },
        surfaceProvider = { attachedSurface },
        pickAt = { x, y, w, h -> hudPass?.pickAt(effectiveVisibleHudIds, ::hudTransformFor, x, y, w, h) },
        pickHud = { hudRootId, x, y, w, h, targetLocalId ->
            hudPass?.pickHud(hudRootId, hudTransformFor(hudRootId), x, y, w, h, targetLocalId)
        },
        onTap = { x, y, w, h ->
            hudPass?.onTap(effectiveVisibleHudIds, ::hudTransformFor, x, y, w, h)
                ?: app.linkpoint.viewer.world.shared.HudTapOutcome.MISS
        },
        activateVirtualPrim = { localId, centerX, centerY, w, h ->
            hudPass?.activateVirtualPrim(effectiveVisibleHudIds, ::hudTransformFor, localId, centerX, centerY, w, h) == true
        },
        onHudMediaPickProvider = { onHudMediaPick },
        onHudClickActionProvider = { onHudClickAction },
        mediaEnabledProvider = { sharedMediaEnabled },
        cameraModeProvider = { cameraRig.mode },
        showHudsInMouselookProvider = { showHudsInMouselook },
        onHudStateMutated = onHudStateMutated,
    )

    override val wornHuds: List<HudOption> get() = hudControls.wornHuds
    override val visibleHudIds: List<Long> get() = hudControls.visibleHudIds
    internal val effectiveVisibleHudIds: List<Long> get() = hudControls.effectiveVisibleHudIds

    override fun onRlvaRestrictionsChanged() {
        val _ = hudControls.syncHudVisibilityRestrictions()
    }
    override val displayedHudId: Long? get() = hudControls.displayedHudId
    override var hudEditLayoutMode: Boolean
        get() = hudControls.hudEditLayoutMode
        set(value) {
            hudControls.hudEditLayoutMode = value
        }

    @Volatile
    override var hudLoupeModeEnabled: Boolean = false

    @Volatile
    override var onHudLoupeStart: ((xPx: Float, yPx: Float) -> Boolean)? = null

    @Volatile
    override var onHudLoupeMove: ((xPx: Float, yPx: Float) -> Unit)? = null

    @Volatile
    override var onHudLoupeCommit: ((xPx: Float, yPx: Float) -> Unit)? = null

    @Volatile
    override var onHudLoupeCancel: (() -> Unit)? = null

    override fun commitHudLoupeTap(xPx: Float, yPx: Float): app.linkpoint.viewer.world.HudPickHit? = hudControls.commitHudLoupeTap(attachedSurface, viewportWidth, viewportHeight, xPx, yPx)
    override val hudScaleFactor: Float get() = hudControls.hudScaleFactor
    override val hudOffsetX: Float get() = hudControls.hudOffsetX
    override val hudOffsetY: Float get() = hudControls.hudOffsetY

    // ---- Lifecycle & timing ----
    internal val displayPowerMonitor = DevicePowerDisplayMonitor(context)
    internal val performanceHintController = RenderPerformanceHintController.create(context)
    internal val framePacing = SharedFramePacingCoordinator(deviceTier = deviceTier)
    internal val frameTelemetry = FramePacingTelemetry(
        gpuDurationSource = FramePerformanceTelemetry.GPU_SOURCE_GLES_EXT_TIMER_QUERY_GPU_ELAPSED,
    )
    internal val frameMetricsBridge = WindowFrameMetricsBridge(frameTelemetry) { currentVSyncDecision.targetFps }
    internal val pssSampler = ThrottledPssSampler(frameTelemetry)
    internal val gpuTimerRing = GlesGpuTimerRing()
    internal val drainedGpuDurationsScratch = LongArray(GlesGpuTimerRing.DEFAULT_MAX_SLOTS)
    internal var frameSyncPhaseNs: Long = 0L
    internal var frameAvatarSkinPhaseNs: Long = 0L
    internal var frameUiPhaseNs: Long = 0L
    internal val frameCounters = GlesFrameCounters()
    internal val lastPostPassTelemetry = GlesPostPassTelemetrySnapshot()
    internal val skipFrameStats = GlesSkipFrameStatsTracker()
    internal val gpuMemoryBreakdown = app.linkpoint.viewer.world.shared.GpuMemoryBreakdown()
    internal val ownedDrawnGeometryTracker = GlesOwnedGeometryTracker()
    internal var godRaysExecutedThisFrame: Boolean = false
    internal var refractionCapturedThisFrame: Boolean = false

    @Volatile internal var vsyncDirty: Boolean = true

    internal val currentVSyncDecision: VSyncDecision get() = framePacing.currentVSyncDecision
    internal val currentBudget: AdaptiveFrameGovernor.BudgetSnapshot get() = framePacing.currentBudget
    internal val appliedThermalTier: ThermalHeadroomTier get() = framePacing.appliedThermalTier
    internal val isThermalThrottling: Boolean get() = appliedThermalTier != ThermalHeadroomTier.NORMAL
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

    @Volatile internal var attachedSurface: WorldSurfaceView? = null

    @Volatile internal var destroyed = false

    @Volatile internal var started = false
    internal var glInitialized = false
    internal var viewportWidth = 1
    internal var viewportHeight = 1
    internal val surfaceScaleState = GlesSurfaceScaleState()
    internal var aspect = 1f

    @Volatile
    internal var lastResolvedBudget: MemoryBudgetProfile = memoryBudgetProfile

    internal var ownLocalId: Long? = null
    internal var targetX = 128f
    internal var targetY = 128f
    internal var targetZ = 30f
    internal var lastAvatarEyeHeight: Float = AvatarRig.eyeOffsetZ(AvatarRig.REST_HEIGHT)
    internal val camPos = FloatArray(3)
    internal val viewCamPos = FloatArray(3)

    @Volatile internal var lastCameraPose: CameraPose =
        CameraPose(Vec3(122f, 128f, 32f), Vec3(128f, 128f, 30f), Vec3(0f, 0f, 1f))

    @Volatile internal var frustumCuller: FrustumCuller? = null
    internal val categoryBeaconCollector = CategoryBeaconCollector()
    internal var lastStructuralVersion = -1L
    internal var lastSyncedMouselook: Boolean = false
    internal var lastSyncNanos = 0L
    internal var lastEnvSyncNanos = 0L
    internal var lastInteriorSyncNanos = 0L
    internal val bounceLight = BounceLight()
    internal val adaptiveExposure = AdaptiveExposure()
    internal var adaptiveExposureEv: Float = 0f
    internal var lastSyncedBounceLightLevel: Int = -1
    internal var lastSyncedAdaptiveExposureEnabled: Boolean = false
    internal var lastSyncedPhototoolsExposureOverride: Boolean = false
    internal var lastWeatherShelterCheckNs = 0L
    internal var cachedWeatherSheltered = false
    internal val baseSunLightColor = floatArrayOf(1.0f, 0.95f, 0.85f)
    internal val modulatedSunLightColor = floatArrayOf(1.0f, 0.95f, 0.85f)
    internal var forceSync = true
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
    internal val scratchAffectedObjectIds = HashSet<Long>()
    internal val scratchRevealAvatarIds = ArrayList<Long>()
    internal val pendingTextureIndex = GlesPendingTextureIndex()
    internal val retainedDrawCache = RetainedGlesDrawCache<GlesMeshBuffer>()
    internal var lastHighlightTransparent = false
    internal var lastSecondaryMapsAllowed = true
    internal var lastPbrMaterialsEnabled = true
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
    internal val renderScaleController = GlesRenderScaleController()

    @Volatile internal var renderScaleDirty = true

    @Volatile internal var appliedRenderScale = 1.0f

    @Volatile internal var appliedDynamicResolutionActive = false

    internal fun effectiveDrawDistanceMeters(): Float = WorldRenderOptimization.resolveEffectiveDrawDistanceMeters(
        userDrawDistanceMeters = drawDistanceMeters,
        drawDistanceScale = currentBudget.drawDistanceScale,
    )

    @Volatile internal var lastEffectiveMaxAvatarComplexity: Int = Int.MIN_VALUE

    internal fun resolveAvatarSkinDistances(): WorldRenderOptimization.AvatarSkinDistances = GlesDynamicGeometryStepper.resolveAvatarSkinDistances(
        deviceTier = deviceTier,
        budgetTier = currentBudget.tier,
        batterySaverEnabled = effectiveBatterySaver,
        drawDistanceMeters = effectiveDrawDistanceMeters(),
    )

    internal fun effectiveMaxDrawnObjects(): Int = WorldRenderOptimization.resolveEffectiveMaxDrawnObjects(
        userMaxDrawnObjects = maxDrawnObjects,
        drawnObjectsScale = currentBudget.drawnObjectsScale,
    )

    internal fun effectiveMaxAvatarComplexity(): Int = WorldRenderOptimization.resolveEffectiveMaxAvatarComplexity(
        userMaxAvatarComplexity = avatarTracker.maxAvatarComplexity,
        avatarComplexityScale = currentBudget.avatarComplexityScale,
        deviceTier = deviceTier,
    )

    internal fun currentBudgetSnapshot(): AdaptiveFrameGovernor.BudgetSnapshot = currentBudget

    internal fun appliedRenderScalePercent(): Int = (appliedRenderScale * 100f).roundToInt().coerceIn(50, 100)

    internal val bgPrepWorker = BackgroundFramePrepWorker(
        threadName = "linkpoint-gles-frame-prep",
        tidProvider = { Process.myTid() },
        onWorkerThreadStarted = { tid -> performanceHintController.registerWorkerThread(tid) },
    )
    internal val predictivePreloadCoordinator =
        SharedPredictivePreloadCoordinator(
            bgPrepWorker,
            predictivePreloader,
            session.scene,
            { session.selfId },
            sharedPool,
            textureFetcher,
            peekMaterial = { id -> if (pbrMaterialsEnabled) materialFetcher?.peek(id) else null },
            maxWarmQueueSize = MAX_PREDICTIVE_WARM_QUEUE,
        )
    internal val lightPosRangeBuf = FloatArray(GlesShaderCatalog.MAX_POINT_LIGHTS_ES3 * 4)
    internal val lightColorIntBuf = FloatArray(GlesShaderCatalog.MAX_POINT_LIGHTS_ES3 * 4)
    internal val colorUniformBuf = FloatArray(4)
    internal val emissiveUniformBuf = FloatArray(3)
    internal val bucketBoundTextures = IntArray(6) { -1 }

    internal val sharedTexturePooledListener: (UUID, app.linkpoint.viewer.world.shared.SharedTextureEntry) -> Unit = {
            id,
            _,
        ->
        if (!destroyed && sharedPool.textureStreamer.isVisibleTrack(id)) {
            hasPendingDrawTextures = true
            retainedDrawCache.invalidate()
        }
    }

    internal val viewportPicker = SharedViewportPickCoordinator(
        threadName = "linkpoint-gles-picker",
        session = session,
        cameraRig = cameraRig,
        hudControls = hudControls,
        pickingSupport = pickingSupport,
        isDestroyed = { destroyed },
        isStereoPreviewEnabled = { isEffectiveStereoPreviewActive() },
        isStereoHeadTrackingPaused = { stereoHeadTrackingPaused },
        lastStereoEyesProvider = { lastStereoEyes },
        lastCameraPoseProvider = { lastCameraPose },
        targetProvider = { Vec3(targetX, targetY, targetZ) },
        fovDegreesProvider = { fovDegrees },
        isDiagnosticPickMode = { diagnosticPickMode },
        setDiagnosticPickMode = { diagnosticPickMode = it },
        ownLocalIdProvider = { ownLocalId },
        assetBlacklistProvider = { assetBlacklist },
        buildDiagnosticRayTargets = { activePose, fov ->
            GlesSceneDiagnostics.buildDiagnosticRayTargets(
                session = session,
                drawn = drawn,
                pose = activePose,
                fov = fov,
                culler = frustumCuller,
                selfLocalId = ownLocalId,
                lodFactor = lodFactor,
                textures = textures,
                textureFetcher = textureFetcher,
                waterHiddenLocalIds = waterHiddenLocalIds,
                meshes = meshes,
                sculpts = sculpts,
            )
        },
        onWorldPickProvider = { onWorldPick },
        onWorldSecondaryPickProvider = { onWorldSecondaryPick },
        onDiagnosticPickProvider = { onDiagnosticPick },
        onWorldDoubleTapProvider = { onWorldDoubleTap },
        onWorldTerrainTapProvider = { onWorldTerrainTap },
        mouselookSelfVisibilityProvider = { renderDebugFilter.mouselookSelfVisibility },
        mouselookSelfVisibilitySnapshotProvider = { mouselookSelfVisibilitySnapshot },
        isHeadRiggedMesh = meshes::peekIsHeadRigged,
        buildPickCandidateFilterProvider = { buildPickCandidateFilter },
        onBuildPickFilteredOutProvider = { onBuildPickFilteredOut },
        sharedMediaEnabledProvider = { sharedMediaEnabled },
        isBuildModeSelectionActive = { buildModeSelectionActive },
    )
    internal val worldTouchGrab = SharedInWorldTouchGrabCoordinator(
        session = session,
        viewportPicker = viewportPicker,
        isDestroyed = { destroyed },
        isDiagnosticPickMode = { diagnosticPickMode },
        isHapticsEnabled = { hapticsEnabled },
    )

    @Volatile internal var mouselookSelfVisibilitySnapshot: MouselookSelfVisibilitySnapshot =
        MouselookSelfVisibilitySnapshot.INACTIVE

    override fun setVramBudgetMb(mb: Int) {
        if (destroyed) return
        val profile = MemoryBudgetProfile.forDevice(
            maxHeapBytes = memoryBudgetProfile.maxHeapBytes,
            totalDeviceRamBytes = memoryBudgetProfile.totalDeviceRamBytes,
            vramBudgetMb = mb,
            isLowRamDevice = memoryBudgetProfile.isLowRamDevice,
            deviceTier = deviceTier,
        )
        lastResolvedBudget = profile
        pendingBudget.request(profile)
        sharedPool.applyBudgetProfile(profile)
    }

    override fun setAvatarComplexitySettings(
        maxArc: Int,
        overrides: Map<UUID, AvatarRenderOverride>,
        alwaysShowFriends: Boolean,
        friendIds: Set<UUID>,
    ) {
        avatarTracker.maxAvatarComplexity = maxArc
        avatarTracker.avatarOverrides = overrides
        avatarTracker.alwaysShowFriends = alwaysShowFriends
        avatarTracker.friendAvatarIds = friendIds
        lastEffectiveMaxAvatarComplexity = effectiveMaxAvatarComplexity()
        forceSync = true
    }

    @Volatile internal var assetBlacklist: AssetBlacklistSnapshot = AssetBlacklistSnapshot.EMPTY
    internal val blacklistVersion = AtomicLong(0L)

    override fun setAssetBlacklist(snapshot: AssetBlacklistSnapshot) {
        if (assetBlacklist == snapshot) return
        assetBlacklist = snapshot
        blacklistVersion.incrementAndGet()
        forceSync = true
    }

    @Volatile internal var griefGuard: GriefGuardCoordinator? = null

    @Volatile internal var griefPanicShieldActive: Boolean = false

    @Volatile internal var safeArrivalOverrideActive: Boolean = false

    override fun setGriefGuard(coordinator: GriefGuardCoordinator?) {
        griefGuard = coordinator
        avatarTracker.griefGuard = coordinator
    }

    override fun setGriefPanicShieldActive(active: Boolean) {
        if (griefPanicShieldActive == active) return
        griefPanicShieldActive = active
        avatarTracker.forceJellyDollNonSelf = griefPanicShieldActive || safeArrivalOverrideActive
        forceSync = true
    }

    override fun setSafeArrivalOverrideActive(active: Boolean) {
        if (safeArrivalOverrideActive == active) return
        safeArrivalOverrideActive = active
        avatarTracker.forceJellyDollNonSelf = griefPanicShieldActive || safeArrivalOverrideActive
        forceSync = true
    }

    override fun avatarComplexityOf(avatarId: UUID): AvatarComplexityReport? = avatarTracker.complexityReportFor(avatarId)

    override var onSelfComplexityUpdated: ((AvatarComplexityReport?) -> Unit)?
        get() = avatarTracker.onSelfComplexityUpdated
        set(value) {
            avatarTracker.onSelfComplexityUpdated = value
        }

    override fun selfComplexityReport(): AvatarComplexityReport? = avatarTracker.selfComplexityReport()

    override var onNearbyComplexityUpdated: ((Map<UUID, AvatarComplexityReport>) -> Unit)?
        get() = avatarTracker.onNearbyComplexityUpdated
        set(value) {
            avatarTracker.onNearbyComplexityUpdated = value
        }

    override fun nearbyComplexityReports(): Map<UUID, AvatarComplexityReport> = avatarTracker.nearbyComplexityReports()

    override fun updateRenderDebugFilter(transform: (RenderDebugFilter) -> RenderDebugFilter) {
        val prevHighlight = renderDebugFilter.highlightTransparent
        val prevMouselookVis = renderDebugFilter.mouselookSelfVisibility
        val prevWireframe = renderDebugFilter.showWireframe
        val next = transform(renderDebugFilter)
        renderDebugFilter = next
        if (prevHighlight != next.highlightTransparent || prevMouselookVis != next.mouselookSelfVisibility) {
            retainedDrawCache.invalidate()
        }
        if (prevWireframe && !next.showWireframe) {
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
        renderDebugFilter = RenderDebugFilter(mouselookSelfVisibility = keepMouselook)
        if (prevHighlight || prevMouselookVis != keepMouselook) {
            retainedDrawCache.invalidate()
        }
        if (prevWireframe) {
            pendingWireframeBufferEvict = true
        }
        forceSync = true
    }

    override fun hudTransformFor(id: Long): HudLayoutTransform = hudControls.hudTransformFor(id)
    override fun hudLayoutSnapshots(): Map<Long, HudLayoutTransform> = hudControls.hudLayoutSnapshots()

    override fun selectHud(id: Long?) = hudControls.selectHud(id)

    override fun setHudVisible(id: Long, visible: Boolean) = hudControls.setHudVisible(id, visible)

    override fun toggleHudVisibility(id: Long) = hudControls.toggleHudVisibility(id)

    override fun bringHudToFront(id: Long): Boolean = hudControls.bringHudToFront(id)

    override fun showAllHuds() = hudControls.showAllHuds()

    override fun hideAllHuds() = hudControls.hideAllHuds()

    override fun suppressAllHudsTemporarily(): MultiHudState.HudVisibilitySnapshot = hudControls.suppressAllHudsTemporarily()

    override fun restoreTemporaryHudSuppression(snapshot: MultiHudState.HudVisibilitySnapshot) = hudControls.restoreTemporaryHudSuppression(snapshot)

    override fun startEditingHud(id: Long) = hudControls.startEditingHud(id)

    override fun adjustHudScale(delta: Float) = hudControls.adjustHudScale(delta)

    override fun nudgeHudOffset(deltaX: Float, deltaY: Float) = hudControls.nudgeHudOffset(deltaX, deltaY)

    override fun nudgeCameraPitch(deltaRadians: Float) {
        cameraRig.orbit(deltaYaw = 0f, deltaPitch = deltaRadians)
        attachedSurface?.invalidateVirtualNodes()
    }

    override fun activateFocusedHudPrim(): Boolean = hudControls.activateFocusedHudPrim()

    override fun resetHudLayout() = hudControls.resetHudLayout()

    override fun setGlobalHudLayout(
        globalScale: Float,
        paddingH: Float,
        paddingTop: Float,
        paddingBottom: Float,
    ) = hudControls.setGlobalHudLayout(globalScale, paddingH, paddingTop, paddingBottom)

    override fun restoreHudLayout(
        displayedHudId: Long?,
        scaleFactor: Float,
        offsetX: Float,
        offsetY: Float,
        visibleHudIds: List<Long>,
        layouts: Map<Long, HudLayoutTransform>,
        knownWornHudIds: List<Long>,
    ) = hudControls.restoreHudLayout(
        displayedHudId = displayedHudId,
        scaleFactor = scaleFactor,
        offsetX = offsetX,
        offsetY = offsetY,
        visibleHudIds = visibleHudIds,
        layouts = layouts,
        knownWornHudIds = knownWornHudIds,
    )

    override fun currentEyePosition(): Vec3 = lastCameraPose.eye

    override fun pickAtScreen(xPx: Float, yPx: Float): PickHit? = viewportPicker.pickAtScreen(xPx, yPx, viewportWidth, viewportHeight)

    override fun pickTerrainAtScreen(xPx: Float, yPx: Float): Vec3? = viewportPicker.pickTerrainAtScreen(xPx, yPx, viewportWidth, viewportHeight)

    override fun pickHudLabelAtScreen(xPx: Float, yPx: Float): String? {
        val w = viewportWidth
        val h = viewportHeight
        if (w <= 0 || h <= 0) return null
        val hudHit = hudPass?.pickAt(effectiveVisibleHudIds, ::hudTransformFor, xPx, yPx, w, h) ?: return null
        val obj = session.scene.get(hudHit.pick.localId)
        val props = session.objectPropertiesFor(hudHit.pick.localId, obj?.fullId)
        return props?.name?.takeIf { it.isNotBlank() }
            ?: obj?.text?.lineSequence()?.firstOrNull()?.trim()?.takeIf { it.isNotBlank() }
            ?: hudHit.point.name
    }

    override fun requestStylusContextPick(xPx: Float, yPx: Float): Boolean {
        val sv = attachedSurface ?: return false
        return viewportPicker.dispatchStylusContextPick(sv, xPx, yPx) { hit ->
            (onStylusContextMenu ?: onWorldPick)?.invoke(hit)
        }
    }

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
        sv.onSurfaceTap = { x, y -> dispatchViewportTap(sv, x, y) }
        sv.onSurfaceDoubleTap = { x, y -> dispatchViewportDoubleTap(sv, x, y) }
        sv.virtualNodesProvider = { w, h -> buildVirtualAccessibilityNodes(w, h) }
        sv.virtualNodeClickHandler = { node, w, h -> handleVirtualNodeClick(node, w, h) }
        activeTouchController?.dispatchCancel()
        val touchController = createTouchController().apply {
            setTouchInputSuppressed(viewportTouchSuppressed)
        }
        activeTouchController = touchController
        sv.isPointerGestureActiveProvider = { touchController.isPointerGestureActive }
        sv.isViewportPointerSuppressedProvider = { isViewportHoverSuppressed() }
        sv.onMouseHover = { x, y, width, height -> dispatchViewportHover(sv, x, y, width, height) }
        sv.onMouseHoverExit = { clearViewportHover() }
        sv.setOnTouchListener(touchController)
    }

    override fun cancelActiveTouchGestures() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            activeTouchController?.dispatchCancel()
        } else {
            val _ = mainHandler.post { activeTouchController?.dispatchCancel() }
        }
    }

    override fun setViewportTouchSuppressed(suppressed: Boolean) {
        viewportTouchSuppressed = suppressed
        if (suppressed) {
            clearViewportHover()
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            activeTouchController?.setTouchInputSuppressed(suppressed)
        } else {
            val _ = mainHandler.post { activeTouchController?.setTouchInputSuppressed(viewportTouchSuppressed) }
        }
    }

    override fun setViewportHoverSuppressed(suppressed: Boolean) {
        viewportHoverSuppressed = suppressed
        if (suppressed) {
            clearViewportHover()
        }
    }

    override fun clearViewportHover() {
        viewportPicker.clearHover()
        _hoveredWorldTarget.value = null
        if (Looper.myLooper() == Looper.getMainLooper()) {
            attachedSurface?.clearMouseHoverState(notifyExit = false)
        } else {
            val _ = mainHandler.post {
                attachedSurface?.clearMouseHoverState(notifyExit = false)
            }
        }
    }

    internal fun dispatchViewportDoubleTap(hostView: android.view.View, tapX: Float, tapY: Float): Boolean = viewportPicker.dispatchViewportDoubleTap(hostView, tapX, tapY)

    override fun start() {
        if (!started && !destroyed) {
            started = true
            val _ = framePacing.resetOnLifecycleTransition(resetRenderedTimestamp = true, resetLoadState = true)
            frameTelemetry.resetWindow()
            presentationPacing.reset()
            vsyncDirty = true
            displayPowerMonitor.start(attachedSurface?.display)
            frameMetricsBridge.attach(attachedSurface)
            pssSampler.start()
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    override fun stop() {
        cubemapCapture.onLifecycleStoppedOrDestroyed()
        activeTouchController?.dispatchCancel()
        hudControls.cancelActiveHudGrab()
        worldTouchGrab.cancelActiveGrab()
        started = false
        lastFrameNanos = 0L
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

    override fun surfaceCreated(holder: SurfaceHolder) {
        if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, attachedSurface?.holder)) return
        when (glContext.attachWindowSurfaceStatus(holder.surface)) {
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
        surfaceScaleState.onSurfaceChanged(width, height)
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
            texBytesUsed = computeGpuMemoryBreakdown().textureBytes,
            gpuTextureEvictions = tex?.gpuTextureEvictions ?: 0L,
            gpuTextureEvictedBytes = tex?.gpuTextureEvictedBytes ?: 0L,
            skipFrameIdleCount = skipFrameStats.idleCount,
            skipFrameSpuriousCount = skipFrameStats.spuriousCount,
            skipFrameDisplayStuffedCount = skipFrameStats.displayStuffedCount,
            skipFrameReclaimMemoryCount = skipFrameStats.reclaimMemoryCount,
        )
    }

    internal val attachmentTriangleLookup: (SimObject) -> Int = { obj ->
        val sculpt = obj.sculpt
        if (sculpt != null && sculpt.kind == SculptKind.MESH) {
            meshes.peekTriangleCount(sculpt.assetId) ?: AvatarComplexity.defaultTriangleEstimate(obj)
        } else {
            AvatarComplexity.defaultTriangleEstimate(obj)
        }
    }

    internal val attachmentFaceCountLookup: (SimObject) -> Int? = { obj ->
        drawn[obj.localId]?.faces?.size?.takeIf { it > 0 }
            ?: obj.sculpt?.takeIf { it.kind == SculptKind.MESH }?.let { meshes.peekFaceCount(it.assetId) }
    }

    internal val attachmentIsRiggedLookup: (SimObject) -> Boolean = { obj ->
        drawn[obj.localId]?.isRiggedAttachment == true ||
            (obj.sculpt?.takeIf { it.kind == SculptKind.MESH }?.let { meshes.peekIsRigged(it.assetId) } == true)
    }

    internal val attachmentNameLookup: (SimObject) -> String? = { obj ->
        session.objectPropertiesFor(obj.localId, obj.fullId)?.name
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
        ): WorldRenderOptimization.AvatarSkinDistances = WorldRenderOptimization.resolveAvatarSkinDistances(
            deviceTier = deviceTier,
            budgetTier = budgetTier,
            batterySaverEnabled = batterySaverEnabled,
            drawDistanceMeters = drawDistanceMeters,
            baseCpuDistanceMeters = AVATAR_SKIN_DISTANCE,
            baseGpuDistanceMeters = AVATAR_GPU_SKIN_DISTANCE,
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
            flexiScratch: FlexiScratchBuffers? = null,
            updateStaticVerticesRaw: FlexiVertexUploader? = null,
            ownerTransformCache: SharedAvatarPoseCoordinator.OwnerTransformCache? = null,
            onDynamicShadowMotion: (() -> Unit)? = null,
            onTransparentSortDirty: (() -> Unit)? = null,
            windDir: Vec3 = FlexibleParams.DEFAULT_WIND_DIR,
            cpuSkinScratch: MeshSkinner.CpuSkinScratch? = null,
            posedBoundsScratch: FloatArray? = null,
            updateRiggedVertices: ((GlesMeshBuffer, MeshFace, Int) -> Unit)? = null,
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
            flexiScratch = flexiScratch,
            updateStaticVerticesRaw = updateStaticVerticesRaw,
            ownerTransformCache = ownerTransformCache,
            onDynamicShadowMotion = onDynamicShadowMotion,
            onTransparentSortDirty = onTransparentSortDirty,
            windDir = windDir,
            cpuSkinScratch = cpuSkinScratch,
            posedBoundsScratch = posedBoundsScratch,
            updateRiggedVertices = updateRiggedVertices,
        )
    }

    internal val particleBatches = ParticleBatchSet()
    internal var cachedMuteEntries: List<app.linkpoint.core.model.MuteEntry>? = null
    internal var cachedMutedParticleIds: Set<UUID> = emptySet()

    internal fun updateWornHuds() = hudControls.updateWornHuds(ownLocalId)

    internal fun dispatchViewportTap(
        hostView: android.view.View,
        tapX: Float,
        tapY: Float,
    ): Boolean = viewportPicker.dispatchViewportTap(hostView, tapX, tapY)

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
    ): Int = computeGlesObjectSignature(
        o = o,
        lod = lod,
        ownerKey = ownerKey,
        gpuSkinningEnabled = gpuSkinningEnabled,
        maxBonesSupported = maxBonesSupported,
        attachmentPoint = attachmentPoint,
        animeshRootLocalId = session.scene.animeshRoot(o)?.localId ?: 0L,
        foliageTerrainKey = if (o.isGrass) FoliageMeshGenerator.terrainConformanceKey(o, session.heightmap) else 0L,
    )

    override fun trimMemory(aggressive: Boolean) {
        trimMemory(if (aggressive) MemoryTrimTier.AGGRESSIVE else MemoryTrimTier.NORMAL)
    }

    override fun trimMemory(tier: MemoryTrimTier) {
        trimDispatcher.requestTrim(tier)
    }

    fun memoryResidencySnapshot(): app.linkpoint.viewer.RendererMemoryResidency {
        if (destroyed) {
            return app.linkpoint.viewer.RendererMemoryResidency(0L, 0L, false, 0)
        }
        val gpuMem = computeGpuMemoryBreakdown(app.linkpoint.viewer.world.shared.GpuMemoryBreakdown())
        return app.linkpoint.viewer.RendererMemoryResidency(
            gpuTextureBytes = gpuMem.textureBytes,
            gpuGeometryBytes = gpuMem.geometryBytes,
            pendingTrim = pendingTrim.isPending,
            drawnCount = drawn.size,
        )
    }

    override fun updateDeviceTier(tier: DeviceTier) {
        if (destroyed) return
        // A transition may have been consumed but not yet applied; a same-tier request can supersede it.
        pendingDeviceTier.request(tier)
    }

    override fun invalidateGpuCaches(
        flushTextures: Boolean,
        flushGeometry: Boolean,
        flushMedia: Boolean,
    ) {
        if (destroyed) return
        pendingGpuCacheFlush.request(
            flushTextures = flushTextures,
            flushGeometry = flushGeometry,
            flushMedia = flushMedia,
        )
    }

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
                deviceTier = tier
                if (glInitialized) {
                    softwareRendererCaps = resolveGlesSoftwareRendererCapabilities(
                        isSoftwareRenderer = softwareRendererCaps.isSoftwareRenderer,
                        maxTextureSize = glContext.maxTextureSize,
                        deviceTier = tier,
                    )
                }
                val tierResult = framePacing.updateDeviceTier(tier)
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
                if (tierResult.shadowsDirty || tierResult.postProcessingDirty || tierResult.budgetTierChanged || effectiveArcChanged) {
                    forceSync = true
                }
                retainedDrawCache.invalidate()
            },
            applyGlCleanup = { tier ->
                val hadAllocatedConstrainedTargets = tier == DeviceTier.CONSTRAINED && hasAllocatedOffscreenPostTargets()
                envPasses?.updateDeviceTier(tier)
                shaders?.updateWarmupPolicy(deviceTier = tier, shadowDetail = shadowDetail)
                textures?.updateDeviceTier(tier)
                skyIblManager?.updateDeviceTier(tier)
                applyResolvedBudgetOnGlThread(lastResolvedBudget)
                if (tier == DeviceTier.CONSTRAINED) {
                    resetLocalProbeBindingState()
                    if (hadAllocatedConstrainedTargets || hasAllocatedOffscreenPostTargets()) {
                        postBloomPass?.releaseTargets()
                        waterReflectionPass?.releaseTargets()
                        localProbeCapturePass?.releaseTargets()
                        planarMirrorPass?.releaseTargets()
                        envPasses?.releaseShadowTargets()
                        envPasses?.releaseTerrainPbrArrays()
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
        envPasses?.hasAllocatedTerrainPbrArrays == true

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
