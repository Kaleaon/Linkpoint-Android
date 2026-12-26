package app.linkpoint.viewer.world.gles

import android.content.Context
import android.opengl.GLES20
import android.opengl.Matrix
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.view.Choreographer
import android.view.Surface
import android.view.SurfaceHolder
import android.view.ViewConfiguration
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.diagnostics.DiagnosticPickHit
import app.linkpoint.core.diagnostics.FramePerformanceTelemetry
import app.linkpoint.core.diagnostics.MouselookSelfVisibility
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.diagnostics.SceneDiagnosticsSnapshot
import app.linkpoint.core.env.AuroraAtmosphere
import app.linkpoint.core.env.AuroraAtmosphereFrame
import app.linkpoint.core.env.AuroraRenderSettings
import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.env.EnvSample
import app.linkpoint.core.env.PrecipitationKind
import app.linkpoint.core.env.Sky
import app.linkpoint.core.env.WeatherEngine
import app.linkpoint.core.env.WeatherFrame
import app.linkpoint.core.env.WeatherSettings
import app.linkpoint.core.image.J2kHeader
import app.linkpoint.core.image.TextureCompressionProfile
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.parcel.BanLineMode
import app.linkpoint.core.scene.AdaptiveExposure
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.AlphaResolver
import app.linkpoint.core.scene.AnimFetcher
import app.linkpoint.core.scene.AssetBlacklistSnapshot
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.AvatarBodyMesh
import app.linkpoint.core.scene.AvatarComplexity
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarPose
import app.linkpoint.core.scene.AvatarPoseState
import app.linkpoint.core.scene.AvatarPoser
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.BounceLight
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CategoryBeacon
import app.linkpoint.core.scene.CategoryBeaconCollector
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.CinematicLookComparisonState
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.ClassicVertexMorphWeights
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.FoliageMeshGenerator
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.GriefGuardCoordinator
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LegacyMaterialFetcher
import app.linkpoint.core.scene.LegacySurfaceMaterial
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.LocalReflectionProbeAmbiance
import app.linkpoint.core.scene.MaterialFetcher
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.MeshLod
import app.linkpoint.core.scene.MeshSkinner
import app.linkpoint.core.scene.MouselookSelfVisibilitySnapshot
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.ParticleBatchSet
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.PlanarMirrorMath
import app.linkpoint.core.scene.PlanarUvCacheKey
import app.linkpoint.core.scene.PlanarUvProjector
import app.linkpoint.core.scene.PredictiveTexturePreloader
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ReflectionProbeEvaluator
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.ResolvedCinematicGrade
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Sculpt
import app.linkpoint.core.scene.SculptFetcher
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SpecularChannelMode
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.StudioLight
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.ToneMapperCurve
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.core.scene.effectiveBaseColorTexture
import app.linkpoint.core.scene.effectiveSlotTexture
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.AvatarSilhouetteBindingLogic
import app.linkpoint.viewer.world.BoundedGpuGeometryCache
import app.linkpoint.viewer.world.DevicePowerDisplayMonitor
import app.linkpoint.viewer.world.DrawnRetentionPolicy
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.Geometry
import app.linkpoint.viewer.world.GlesRiggedMeshCacheKey
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.GraphicsQualitySnapshot
import app.linkpoint.viewer.world.HudLayoutTransform
import app.linkpoint.viewer.world.HudOption
import app.linkpoint.viewer.world.Lighting
import app.linkpoint.viewer.world.LitMaterial
import app.linkpoint.viewer.world.LocalBoxProbeBindingLogic
import app.linkpoint.viewer.world.Materials
import app.linkpoint.viewer.world.MultiHudState
import app.linkpoint.viewer.world.NativeTextureCompressor
import app.linkpoint.viewer.world.PendingBudgetSignal
import app.linkpoint.viewer.world.PendingDeviceTierSignal
import app.linkpoint.viewer.world.PendingGpuCacheFlushSignal
import app.linkpoint.viewer.world.PendingTrimSignal
import app.linkpoint.viewer.world.RenderBackendProbe
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.RenderPerformanceHintController
import app.linkpoint.viewer.world.RenderThreadTrimDispatcher
import app.linkpoint.viewer.world.SurfaceCallbackPolicy
import app.linkpoint.viewer.world.TerrainLodPolicy
import app.linkpoint.viewer.world.ThermalHeadroomTier
import app.linkpoint.viewer.world.VSyncDecision
import app.linkpoint.viewer.world.VSyncMode
import app.linkpoint.viewer.world.ViewportHoverTarget
import app.linkpoint.viewer.world.ViewportTapDetector
import app.linkpoint.viewer.world.ViewportTouchController
import app.linkpoint.viewer.world.VirtualWorldNode
import app.linkpoint.viewer.world.WorldRenderEngine
import app.linkpoint.viewer.world.WorldRenderOptimization
import app.linkpoint.viewer.world.WorldRenderOptimization.RenderResolutionProfile
import app.linkpoint.viewer.world.WorldStats
import app.linkpoint.viewer.world.WorldSurfaceView
import app.linkpoint.viewer.world.effectiveWorldLodFactor
import app.linkpoint.viewer.world.isClassicAvatarSkinFace
import app.linkpoint.viewer.world.isNonPbrBomSkinFace
import app.linkpoint.viewer.world.recomputeMemoryBudgetForDeviceTier
import app.linkpoint.viewer.world.resizeAndSweepGpuGeometryCaches
import app.linkpoint.viewer.world.resolveEffectiveLegacyBumpiness
import app.linkpoint.viewer.world.resolveEffectiveMrOrSpecTextureId
import app.linkpoint.viewer.world.resolveEffectiveNormalTextureId
import app.linkpoint.viewer.world.resolveTerrainPbrEnabled
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.AvatarLoadPhase
import app.linkpoint.viewer.world.shared.BackgroundFramePrepWorker
import app.linkpoint.viewer.world.shared.CubemapCaptureCoordinator
import app.linkpoint.viewer.world.shared.FlexiScratchBuffers
import app.linkpoint.viewer.world.shared.FramePacingTelemetry
import app.linkpoint.viewer.world.shared.FreezeFrameClock
import app.linkpoint.viewer.world.shared.GizmoHandleId
import app.linkpoint.viewer.world.shared.LocalLightBudgeter
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
import app.linkpoint.viewer.world.shared.ProjectedGizmoState
import app.linkpoint.viewer.world.shared.ProjectedLookAtCrosshair
import app.linkpoint.viewer.world.shared.ProjectedScriptErrorBadge
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import app.linkpoint.viewer.world.shared.ResolvedEffectsBudget
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedAvatarRevealCoordinator
import app.linkpoint.viewer.world.shared.SharedCrowdBudgetPolicy
import app.linkpoint.viewer.world.shared.SharedEffectsBudgetResolver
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
import app.linkpoint.viewer.world.shared.SharedSecondaryMaterialMapPolicy
import app.linkpoint.viewer.world.shared.SharedSurfaceFrameRateApplier
import app.linkpoint.viewer.world.shared.SharedViewportPickCoordinator
import app.linkpoint.viewer.world.shared.SharedWaterPrimSyncCache
import app.linkpoint.viewer.world.shared.SharedWorldPickingSupport
import app.linkpoint.viewer.world.shared.SplitAvatarBodyOwnership
import app.linkpoint.viewer.world.shared.SplitSpecularKey
import app.linkpoint.viewer.world.shared.SplitSpecularPackCache
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.ThrottledPssSampler
import app.linkpoint.viewer.world.shared.ViewportGizmoCallbacks
import app.linkpoint.viewer.world.shared.ViewportGizmoConfig
import app.linkpoint.viewer.world.shared.ViewportGizmoController
import app.linkpoint.viewer.world.shared.WindowFrameMetricsBridge
import app.linkpoint.viewer.world.shared.defaultTextureUsage
import app.linkpoint.viewer.world.shared.resolveProgressiveSpecular
import app.linkpoint.viewer.world.shouldAllowStereoPreviewForRenderer
import app.linkpoint.viewer.world.shouldRunHeadlessBackgroundWarmup
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Collections
import java.util.IdentityHashMap
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Clean-room Lumiya-inspired OpenGL ES 3.0 (with automatic ES 2.0 fallback) 3D renderer for
 * Linkpoint. Implements [WorldRenderEngine] with full parity for prims, LLMesh, sculpts,
 * rigged avatars (GPU bone palette on ES 3.0 + CPU fallback), Animesh, ARC JellyDolls,
 * WindLight/EEP sky, terrain splatmap, animated water & water prims, particles, 3D beacon,
 * worn orthographic HUDs, 3D picking, TalkBack virtual nodes, and full scene diagnostics.
 */
class GlesWorldRenderer(
    private val context: Context,
    private val session: ViewerSession,
    private val meshes: MeshFetcher,
    private val textureFetcher: TextureFetcher,
    private val sculpts: SculptFetcher,
    private val materialFetcher: MaterialFetcher? = null,
    animFetcher: AnimFetcher? = null,
    private val predictivePreloader: PredictiveTexturePreloader = PredictiveTexturePreloader(),
    private val sharedPool: SharedRenderResourcePool = SharedRenderResourcePool(),
    private val legacyMaterialFetcher: LegacyMaterialFetcher? = null,
    private val memoryBudgetProfile: MemoryBudgetProfile = MemoryBudgetProfile.forAndroidContext(context),
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    private val multiHudState: MultiHudState = MultiHudState(
        minScale = HUD_SCALE_MIN,
        maxScale = HUD_SCALE_MAX,
        maxOffset = HUD_OFFSET_MAX,
    ),
    private val onHudStateMutated: (immediate: Boolean) -> Unit = {},
) : WorldRenderEngine,
    SurfaceHolder.Callback,
    Choreographer.FrameCallback {
    @Volatile
    private var deviceTier: DeviceTier = deviceTier

    override val backend: RenderEngineBackend = RenderEngineBackend.OPENGL_ES

    private val glContext = GlesContextManager()
    private var softwareRendererCaps: GlesSoftwareRendererCapabilities = GlesSoftwareRendererCapabilities.HARDWARE_DEFAULT
    private val useEs3Pipeline: Boolean
        get() = glContext.isEs3 && softwareRendererCaps.allowEs3ShaderPipeline
    private var shaders: GlesShaderLibrary? = null
    private val uniformBuffers = GlesUniformBuffers()
    private val drawShadowState = GlesDrawShadowState()
    private var textures: GlesTextureCache? = null
    private var envPasses: GlesEnvironmentPasses? = null
    private var skyIblManager: GlesSkyIblManager? = null
    private var lastAppliedDynamicSkyIbl: Boolean? = null
    private var lastAllowedDynamicSkyIblRebuild: Boolean? = null
    private var enclosingLocalProbeObj: SimObject? = null
    private val localProbeAmbiance = LocalReflectionProbeAmbiance()
    private val localProbeCrossFade = GlesLocalProbeCrossFade()
    private var localProbeCapturePass: GlesLocalProbeCapturePass? = null
    private var planarMirrorPass: GlesPlanarMirrorPass? = null
    private var activeLocalProbeTexId: Int = 0
    private var activeLocalProbeUniforms: LocalBoxProbeBindingLogic.BoxProbeUniforms? = null
    private val filteredOpaqueBatchScratch = GlesOpaqueBatchScratch<GlesMeshBuffer>()
    private val sceneCullerScratch = SharedSceneCuller.Scratch()
    private var offscreenReflectionPassActive: Boolean = false
    private var lastFrameDtSeconds: Float = 0f
    private var lastItemMirrorActive: Boolean = false
    private val parcelOverlayRenderer = GlesParcelOverlayRenderer()
    private val physicsOverlayRenderer = GlesPhysicsOverlayRenderer(session, meshes)

    @Volatile
    private var pendingWireframeBufferEvict: Boolean = false
    private val requestTerrainMaterial: (UUID) -> Unit = { matId ->
        val _ = materialFetcher?.request(matId)
    }
    private val peekTerrainMaterial: (UUID) -> GltfMaterial? = { matId ->
        materialFetcher?.peek(matId)
    }
    private var hudPass: GlesHudPass? = null
    private var hudStreamPollAllowed: Boolean = false
    private var hudMediaFrameCreatedThisFrame: Boolean = false
    private var postBloomPass: GlesPostBloomPass? = null
    private var waterReflectionPass: GlesWaterPlanarReflectionPass? = null
    private val reflectionCulling = GlesPlanarReflectionCullingState()
    private val avatarTracker = SharedAvatarPoseCoordinator(animFetcher)
    private val avatarRevealCoordinator = SharedAvatarRevealCoordinator()
    private val pendingRiggedAttachmentOwners = HashSet<Long>()
    private val lighting = Lighting()
    private var latestEnvSample: EnvSample = session.environment.value.sample(System.currentTimeMillis() / 1000.0)
    private var latestAuroraFrame: AuroraAtmosphereFrame =
        AuroraAtmosphere.evaluate(
            sample = latestEnvSample,
            cameraPose = CameraPose(Vec3(128f, 120f, 24f), Vec3(128f, 128f, 22f)),
            aspectRatio = 1f,
            waterHeight = 20f,
            timeSeconds = 0f,
        )

    private data class PrimCacheKey(
        val params: PrimParams,
        val mirrorMask: Int,
        val detail: Int = 24,
        val planarKey: PlanarUvCacheKey? = null,
    )
    private val legacyBumpCache = GlesLegacyBumpCache(stagingPool = sharedPool.textureStagingPool)
    private val splitSpecularPackCache: SplitSpecularPackCache
        get() = sharedPool.splitSpecularPackCache
    private val splitSpecularGpuCache = GlesSplitSpecularCache(
        maxEntries = memoryBudgetProfile.gpuSplitSpecularCacheEntries,
        maxBytes = memoryBudgetProfile.gpuSplitSpecularCacheBytes,
        stagingPool = sharedPool.textureStagingPool,
    )

    private data class GlesSpecularBinding(
        val glId: Int,
        val isTopDown: Boolean,
        val isSrgb: Boolean,
    )

    private data class MeshCacheKey(
        val assetId: UUID,
        val lod: String,
        val mirrorMask: Int,
        val planarKey: PlanarUvCacheKey? = null,
    )

    private var lastRegionHandle = 0L
    private val mainHandler = Handler(Looper.getMainLooper())
    private val pendingTrim = PendingTrimSignal()
    private val pendingBudget = PendingBudgetSignal()
    private val pendingDeviceTier = PendingDeviceTierSignal()
    private val pendingGpuCacheFlush = PendingGpuCacheFlushSignal()
    private val trimDispatcher = RenderThreadTrimDispatcher(
        pendingTrim = pendingTrim,
        mainHandler = mainHandler,
        isStarted = { started },
        isDestroyed = { destroyed },
        onDrainStopped = { drainPendingTrimWhenStopped() },
    )
    private val drawn = HashMap<Long, GlesDrawnObject>()
    private val dynamicDrawnIndex = GlesDynamicDrawnIndex()
    private val animatedDrawnIds: MutableSet<Long> get() = dynamicDrawnIndex.animatedDrawnIds
    private val flexDrawnIds: MutableSet<Long> get() = dynamicDrawnIndex.flexDrawnIds
    private val flexiScratch = FlexiScratchBuffers()
    private val cpuSkinScratch = MeshSkinner.CpuSkinScratch()
    private val ownerTransformCache = SharedAvatarPoseCoordinator.OwnerTransformCache()
    private val attachmentTransformScratch = SharedAvatarPoseCoordinator.AttachmentWorldTransformScratch()
    private val scratchTx = FloatArray(16)
    private val posedBoundsScratch = FloatArray(MeshSkinner.POSED_BOUNDS_SCRATCH_SIZE)
    private val animeshCullRadii = HashMap<Long, Float>()
    private val animeshCullRadiusLookup: (Long) -> Float? = { animeshCullRadii[it] }
    private var initialPaletteScratch: FloatArray? = null
    private var flexiFrameCounter = 0L
    private val glesFlexiVertexUploader = GlesDynamicGeometryStepper.FlexiVertexUploader { buf, vertexCount, positions, normals, uvs, boundsMinMax ->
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
    private var readyAttachmentsVersion: Long = 0L
    private val primCache = BoundedGpuGeometryCache<PrimCacheKey, GlesMeshBuffer>(
        maxEntries = memoryBudgetProfile.gpuPrimCacheEntries,
        maxEstimatedBytes = memoryBudgetProfile.gpuPrimCacheBytes,
        estimateFaceBytes = GlesMeshBuffer::estimatedGpuBytes,
    )
    private val foliageCache = BoundedGpuGeometryCache<SharedGeometryKey.Foliage, GlesMeshBuffer>(
        maxEntries = memoryBudgetProfile.gpuFoliageCacheEntries,
        maxEstimatedBytes = memoryBudgetProfile.gpuFoliageCacheBytes,
        estimateFaceBytes = GlesMeshBuffer::estimatedGpuBytes,
    )
    private val meshCache = BoundedGpuGeometryCache<MeshCacheKey, GlesMeshBuffer>(
        maxEntries = memoryBudgetProfile.gpuMeshCacheEntries,
        maxEstimatedBytes = memoryBudgetProfile.gpuMeshCacheBytes,
        estimateFaceBytes = GlesMeshBuffer::estimatedGpuBytes,
    )
    private val riggedCompactedActiveJoints = HashMap<GlesRiggedMeshCacheKey, List<IntArray?>>()
    private val riggedMeshCompactedActiveJoints = HashMap<GlesRiggedMeshCacheKey, IntArray>()
    private val riggedMeshCache = BoundedGpuGeometryCache<GlesRiggedMeshCacheKey, GlesMeshBuffer>(
        maxEntries = memoryBudgetProfile.gpuRiggedMeshCacheEntries,
        maxEstimatedBytes = memoryBudgetProfile.gpuRiggedMeshCacheBytes,
        estimateFaceBytes = GlesMeshBuffer::estimatedGpuBytes,
        onEvictKey = {
            val _ = riggedCompactedActiveJoints.remove(it)
            val _ = riggedMeshCompactedActiveJoints.remove(it)
        },
    )
    private val sculptCache = BoundedGpuGeometryCache<SharedGeometryKey.Sculpt, GlesMeshBuffer>(
        maxEntries = memoryBudgetProfile.gpuSculptCacheEntries,
        maxEstimatedBytes = memoryBudgetProfile.gpuSculptCacheBytes,
        estimateFaceBytes = GlesMeshBuffer::estimatedGpuBytes,
    )
    private val pickingSupport = SharedWorldPickingSupport(
        session.scene,
        meshes,
        sculpts,
        sharedPool,
        lodFactorProvider = { lodFactor },
        animeshPoseProvider = { avatarTracker.animeshPoseFor(it) },
        avatarPoseProvider = { avatarTracker.poseFor(it) },
        heightmapProvider = { session.heightmap },
    )
    private val particleStepCoordinator = SharedParticleStepCoordinator()
    private val waterPrimRenderer = GlesWaterPrimRenderer(scratchPool = sharedPool.geometryScratchPool)
    private val waterPrimSyncCache = SharedWaterPrimSyncCache(
        includeDisplacers = true,
        computeUnderwater = true,
    )
    private val scratchWaterWallItems = ArrayList<GlesDrawItem<GlesMeshBuffer>>()
    private var waterHiddenLocalIds: Set<Long> = emptySet()
    private val activeLights = ArrayList<GlesLightUniform>()
    private val activeProjectors = ArrayList<GlesActiveProjector>()
    private val projectorUniformBuffers = GlesProjectorUniformBuffers()
    private val _studioLightThermalCapActive = MutableStateFlow(false)
    override val studioLightThermalCapActive: StateFlow<Boolean> =
        _studioLightThermalCapActive.asStateFlow()
    private val _liveDofFocusDistanceMeters = MutableStateFlow(CinematicLookSettings.DEFAULT.dofFocusDistanceMeters)
    override val liveDofFocusDistanceMeters: StateFlow<Float> =
        _liveDofFocusDistanceMeters.asStateFlow()
    private var appliedDofFocusDistanceMeters: Float = Float.NaN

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

    @Volatile private var lastStereoEyes: Pair<CameraPose, CameraPose>? = null
    private var lastA11ySyncFingerprint: Int = 0
    private var lastA11ySyncNanos: Long = 0L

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
        private set

    @Volatile override var activeBeacon: WorldBeacon? = null

    private val cubemapCapture = CubemapCaptureCoordinator()
    private var activeFrameCubemapToken: CubemapCaptureCoordinator.FrameToken = CubemapCaptureCoordinator.FrameToken.NONE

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
    private var activeTouchController: ViewportTouchController? = null

    @Volatile
    private var viewportTouchSuppressed: Boolean = false

    @Volatile override var onWorldSecondaryPick: ((PickHit) -> Unit)? = null

    private val _hoveredWorldTarget = MutableStateFlow<ViewportHoverTarget?>(null)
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

    private val lastVisibleCandidateIds = HashSet<Long>()

    private val projectedLabels = SharedProjectedWorldLabelCoordinator()
    override val projectedWorldLabels: StateFlow<List<ProjectedWorldLabel>> get() = projectedLabels.projectedWorldLabels
    override val projectedScriptErrorBadges: StateFlow<List<ProjectedScriptErrorBadge>> get() = projectedLabels.projectedScriptErrorBadges
    override val projectedLookAtCrosshairs: StateFlow<List<ProjectedLookAtCrosshair>> get() = projectedLabels.projectedLookAtCrosshairs

    @Volatile private var lastSelfAvatarLocalId: Long? = null

    private val gizmoController = ViewportGizmoController(
        scene = session.scene,
        ownLocalIdProvider = { lastSelfAvatarLocalId },
        avatarPoseProvider = { avatarTracker.poseFor(it) },
    )
    override val projectedGizmoState: StateFlow<ProjectedGizmoState> get() = gizmoController.gizmoState

    override fun configureGizmo(config: ViewportGizmoConfig) {
        gizmoController.configure(config)
    }

    override fun setGizmoCallbacks(callbacks: ViewportGizmoCallbacks?) {
        gizmoController.setCallbacks(callbacks)
    }

    override fun onGizmoStylusHover(action: Int, xPx: Float, yPx: Float): GizmoHandleId? = gizmoController.onStylusHover(action, xPx, yPx)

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
        private set

    @Volatile
    private var _showHudsInMouselook: Boolean = false

    override var showHudsInMouselook: Boolean
        get() = _showHudsInMouselook
        set(value) {
            if (_showHudsInMouselook != value) {
                _showHudsInMouselook = value
                val _ = hudControls.syncHudVisibilityRestrictions()
            }
        }

    private val hudControls = SharedHudControlCoordinator(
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
    private val effectiveVisibleHudIds: List<Long> get() = hudControls.effectiveVisibleHudIds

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
    private val displayPowerMonitor = DevicePowerDisplayMonitor(context)
    private val performanceHintController = RenderPerformanceHintController.create(context)
    private val framePacing = SharedFramePacingCoordinator(deviceTier = deviceTier)
    private val frameTelemetry = FramePacingTelemetry(
        gpuDurationSource = FramePerformanceTelemetry.GPU_SOURCE_GLES_EXT_TIMER_QUERY_GPU_ELAPSED,
    )
    private val frameMetricsBridge = WindowFrameMetricsBridge(frameTelemetry) { currentVSyncDecision.targetFps }
    private val pssSampler = ThrottledPssSampler(frameTelemetry)
    private val gpuTimerRing = GlesGpuTimerRing()
    private val drainedGpuDurationsScratch = LongArray(GlesGpuTimerRing.DEFAULT_MAX_SLOTS)
    private var frameSyncPhaseNs: Long = 0L
    private var frameAvatarSkinPhaseNs: Long = 0L
    private var frameUiPhaseNs: Long = 0L
    private val frameCounters = GlesFrameCounters()
    private val lastPostPassTelemetry = GlesPostPassTelemetrySnapshot()
    internal val skipFrameStats = GlesSkipFrameStatsTracker()
    private val gpuMemoryBreakdown = GlesGpuMemoryBreakdown()
    private val ownedDrawnGeometryTracker = GlesOwnedGeometryTracker()
    private var godRaysExecutedThisFrame: Boolean = false
    private var refractionCapturedThisFrame: Boolean = false

    @Volatile private var vsyncDirty: Boolean = true

    private val currentVSyncDecision: VSyncDecision get() = framePacing.currentVSyncDecision
    private val currentBudget: AdaptiveFrameGovernor.BudgetSnapshot get() = framePacing.currentBudget
    private val appliedThermalTier: ThermalHeadroomTier get() = framePacing.appliedThermalTier
    private val isThermalThrottling: Boolean get() = appliedThermalTier != ThermalHeadroomTier.NORMAL
    private val effectiveBatterySaver: Boolean get() = framePacing.effectiveBatterySaver

    private fun isEffectiveStereoPreviewActive(width: Int = viewportWidth): Boolean = shouldAllowStereoPreviewForRenderer(
        stereoPreviewEnabled = stereoPreviewEnabled,
        viewportWidth = width,
        deviceTier = deviceTier,
        effectiveBatterySaver = effectiveBatterySaver,
        appliedThermalTier = appliedThermalTier,
        powerStateThermalThrottling = displayPowerMonitor.telemetry.value.powerState.thermalThrottling,
        budgetTier = currentBudget.tier,
    )
    private val surfaceFrameRateApplier = SharedSurfaceFrameRateApplier()
    private val presentationPacing = GlesPresentationPacingPolicy()

    @Volatile private var attachedSurface: WorldSurfaceView? = null

    @Volatile private var destroyed = false

    @Volatile private var started = false
    private var glInitialized = false
    private var viewportWidth = 1
    private var viewportHeight = 1
    private val surfaceScaleState = GlesSurfaceScaleState()
    private var aspect = 1f

    @Volatile
    private var lastResolvedBudget: MemoryBudgetProfile = memoryBudgetProfile

    private var ownLocalId: Long? = null
    private var targetX = 128f
    private var targetY = 128f
    private var targetZ = 30f
    private var lastAvatarEyeHeight: Float = AvatarRig.eyeOffsetZ(AvatarRig.REST_HEIGHT)
    private val camPos = FloatArray(3)
    private val viewCamPos = FloatArray(3)

    @Volatile private var lastCameraPose: CameraPose =
        CameraPose(Vec3(122f, 128f, 32f), Vec3(128f, 128f, 30f), Vec3(0f, 0f, 1f))

    @Volatile private var frustumCuller: FrustumCuller? = null
    private val categoryBeaconCollector = CategoryBeaconCollector()
    private var lastStructuralVersion = -1L
    private var lastSyncedMouselook: Boolean = false
    private var lastSyncNanos = 0L
    private var lastEnvSyncNanos = 0L
    private var lastInteriorSyncNanos = 0L
    private val bounceLight = BounceLight()
    private val adaptiveExposure = AdaptiveExposure()
    private var adaptiveExposureEv: Float = 0f
    private var lastSyncedBounceLightLevel: Int = -1
    private var lastSyncedAdaptiveExposureEnabled: Boolean = false
    private var lastSyncedPhototoolsExposureOverride: Boolean = false
    private var lastWeatherShelterCheckNs = 0L
    private var cachedWeatherSheltered = false
    private val baseSunLightColor = floatArrayOf(1.0f, 0.95f, 0.85f)
    private val modulatedSunLightColor = floatArrayOf(1.0f, 0.95f, 0.85f)
    private var forceSync = true
    private var lastAppliedMaxBonesSupported: Int = -1
    private var lastFrameNanos = 0L
    private var lastBackgroundWarmupNanos = 0L

    @Volatile
    override var freezeFrameEnabled: Boolean = false
    private val freezeFrameClock = FreezeFrameClock()
    private var lastSimFrameNanos: Long = 0L
    private var currentAnimNowNanos: Long = 0L
    private val elapsedSeconds: Float
        get() = freezeFrameClock.elapsedSeconds
    private var frames = 0
    private var fpsClock = 0L

    // Scratch matrices & draw-list buffers (zero allocations per frame)
    private val viewMat = FloatArray(16)
    private val projMat = FloatArray(16)
    private val viewProjMat = FloatArray(16)
    private val skyViewMat = FloatArray(16)
    private val skyViewProjMat = FloatArray(16)
    private val uvAnimScratch = FloatArray(DRAW_UV_SCRATCH_SIZE)
    private val silhouetteUniformScratch = FloatArray(3)
    private val scratchDrawItems = ArrayList<GlesDrawItem<GlesMeshBuffer>>(256)
    private val scratchObjectDrawItems = ArrayList<GlesDrawItem<GlesMeshBuffer>>(16)
    private val scratchAffectedObjectIds = HashSet<Long>()
    private val scratchRevealAvatarIds = ArrayList<Long>()
    private val pendingTextureIndex = GlesPendingTextureIndex()
    private val retainedDrawCache = RetainedGlesDrawCache<GlesMeshBuffer>()
    private var lastHighlightTransparent = false
    private var lastSecondaryMapsAllowed = true
    private var lastPbrMaterialsEnabled = true
    private var sunShadowSceneMotionDirty = false
    private var projectorShadowSceneMotionDirty = false
    private val markSunShadowSceneMotionDirty: () -> Unit = {
        sunShadowSceneMotionDirty = true
        projectorShadowSceneMotionDirty = true
    }
    private var isBuildingDrawItems: Boolean = false
    private var isRebuildingObjectDrawItems: Boolean = false
    private var textureDestroyEpoch: Long = 0L

    @Volatile private var hasPendingDrawTextures: Boolean = true
    private var hasPendingMaterialsInBuild: Boolean = false
    private var lastMaterialCompletionVersion: Long = -1L
    private var lastLegacyMaterialCompletionVersion: Long = -1L
    private var lastBomMaterialVersion: Long = -1L
    private var lastSplitSpecularReadyGeneration: Long = -1L
    private val renderScaleController = GlesRenderScaleController()

    @Volatile private var renderScaleDirty = true

    @Volatile private var appliedRenderScale = 1.0f

    @Volatile private var appliedDynamicResolutionActive = false

    internal fun effectiveDrawDistanceMeters(): Float = WorldRenderOptimization.resolveEffectiveDrawDistanceMeters(
        userDrawDistanceMeters = drawDistanceMeters,
        drawDistanceScale = currentBudget.drawDistanceScale,
    )

    @Volatile private var lastEffectiveMaxAvatarComplexity: Int = Int.MIN_VALUE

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

    private fun resolveActiveRenderResolutionProfile(): RenderResolutionProfile = WorldRenderOptimization.resolveRenderResolutionProfile(
        dynamicResolutionEnabled = dynamicResolutionEnabled,
        drawDistanceMeters = drawDistanceMeters,
        maxDrawnObjects = maxDrawnObjects,
        batterySaverEnabled = effectiveBatterySaver,
        pictureInPictureMode = pictureInPictureMode,
        thermalTier = appliedThermalTier,
        governorMaxScale = currentBudget.dynamicResMaxScale,
        governorMinScale = currentBudget.dynamicResMinScale,
        deviceTier = deviceTier,
        gameMode = displayPowerMonitor.telemetry.value.powerState.gameMode,
    )

    private fun syncAppliedRenderScaleStats(
        scale: Float,
        dynamicResActive: Boolean,
    ) {
        appliedRenderScale = scale
        appliedDynamicResolutionActive = dynamicResActive
        val percent = appliedRenderScalePercent()
        if (stats.maxRenderScalePercent != percent) {
            stats = stats.copy(maxRenderScalePercent = percent)
        }
    }
    private val bgPrepWorker = BackgroundFramePrepWorker(
        threadName = "linkpoint-gles-frame-prep",
        tidProvider = { Process.myTid() },
        onWorkerThreadStarted = { tid -> performanceHintController.registerWorkerThread(tid) },
    )
    private val predictivePreloadCoordinator =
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
    private val lightPosRangeBuf = FloatArray(GlesShaderCatalog.MAX_POINT_LIGHTS_ES3 * 4)
    private val lightColorIntBuf = FloatArray(GlesShaderCatalog.MAX_POINT_LIGHTS_ES3 * 4)
    private val colorUniformBuf = FloatArray(4)
    private val emissiveUniformBuf = FloatArray(3)
    private val bucketBoundTextures = IntArray(6) { -1 }

    private val sharedTexturePooledListener: (UUID, app.linkpoint.viewer.world.shared.SharedTextureEntry) -> Unit = {
            id,
            _,
        ->
        if (!destroyed && sharedPool.textureStreamer.isVisibleTrack(id)) {
            hasPendingDrawTextures = true
            retainedDrawCache.invalidate()
        }
    }

    private val viewportPicker = SharedViewportPickCoordinator(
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
    private val worldTouchGrab = SharedInWorldTouchGrabCoordinator(
        session = session,
        viewportPicker = viewportPicker,
        isDestroyed = { destroyed },
        isDiagnosticPickMode = { diagnosticPickMode },
        isHapticsEnabled = { hapticsEnabled },
    )

    @Volatile private var mouselookSelfVisibilitySnapshot: MouselookSelfVisibilitySnapshot =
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

    @Volatile private var assetBlacklist: AssetBlacklistSnapshot = AssetBlacklistSnapshot.EMPTY
    private val blacklistVersion = AtomicLong(0L)

    override fun setAssetBlacklist(snapshot: AssetBlacklistSnapshot) {
        if (assetBlacklist == snapshot) return
        assetBlacklist = snapshot
        blacklistVersion.incrementAndGet()
        forceSync = true
    }

    @Volatile private var griefGuard: GriefGuardCoordinator? = null

    @Volatile private var griefPanicShieldActive: Boolean = false

    @Volatile private var safeArrivalOverrideActive: Boolean = false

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
    ): SceneDiagnosticsSnapshot {
        val env = envPasses
        val pacingSnapshot = frameTelemetry.snapshot()
        return GlesSceneDiagnostics.captureSnapshot(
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
        if (Looper.myLooper() == Looper.getMainLooper()) {
            activeTouchController?.setTouchInputSuppressed(suppressed)
        } else {
            val _ = mainHandler.post { activeTouchController?.setTouchInputSuppressed(viewportTouchSuppressed) }
        }
    }

    private fun dispatchViewportHover(sv: WorldSurfaceView, hoverX: Float, hoverY: Float, viewWidth: Int, viewHeight: Int) {
        viewportPicker.dispatchViewportHover(
            hoverX = hoverX,
            hoverY = hoverY,
            viewWidth = viewWidth,
            viewHeight = viewHeight,
            resolveHudLabel = { localId, hudRootId -> resolveHoverHudLabel(localId, hudRootId) },
            resolveWorldLabel = { hit -> resolveHoverWorldLabel(hit) },
            postToMainThread = { action -> sv.post(action) },
            onHoverTarget = { target ->
                _hoveredWorldTarget.value = target
                if (attachedSurface === sv) {
                    sv.applyHoverPointerIcon(target?.isInteractive == true)
                }
            },
        )
    }

    private fun clearViewportHover() {
        viewportPicker.clearHover()
        _hoveredWorldTarget.value = null
    }

    private fun resolveHoverHudLabel(localId: Long, hudRootId: Long): String {
        val prim = session.scene.get(localId)
        val root = session.scene.get(hudRootId)
        val primProps = session.objectPropertiesFor(localId, prim?.fullId)
        val rootProps = session.objectPropertiesFor(hudRootId, root?.fullId)
        return primProps?.name?.takeIf { it.isNotBlank() }
            ?: prim?.fullId?.let { session.knownName(it) }?.takeIf { it.isNotBlank() }
            ?: rootProps?.name?.takeIf { it.isNotBlank() }
            ?: root?.fullId?.let { session.knownName(it) }?.takeIf { it.isNotBlank() }
            ?: "HUD #$localId"
    }

    private fun resolveHoverWorldLabel(hit: PickHit): String {
        val targetId = hit.fullId ?: hit.obj.fullId
        return if (hit.isAvatar) {
            targetId?.let { session.knownName(it) }?.takeIf { it.isNotBlank() }
                ?: "Resident"
        } else {
            val props = session.objectPropertiesFor(hit.obj.localId, targetId)
            props?.name?.takeIf { it.isNotBlank() }
                ?: targetId?.let { session.knownName(it) }?.takeIf { it.isNotBlank() }
                ?: "Object #${hit.obj.localId}"
        }
    }

    private fun dispatchViewportDoubleTap(hostView: android.view.View, tapX: Float, tapY: Float): Boolean = viewportPicker.dispatchViewportDoubleTap(hostView, tapX, tapY)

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

    private fun applySurfaceScaleIfNeeded(holder: SurfaceHolder?) {
        if (holder == null) return
        when (
            resolveGlesWorldSurfaceScaleAction(
                surfaceScaleState = surfaceScaleState,
                isHealthyEs3Fbo = glContext.isEs3 &&
                    softwareRendererCaps.allowOffscreenPostProcessing &&
                    postBloomPass?.isFboBroken != true,
                deviceTier = deviceTier,
                batterySaverEnabled = effectiveBatterySaver,
                pictureInPictureMode = pictureInPictureMode,
                thermalTier = appliedThermalTier,
            )
        ) {
            GlesSurfaceScaleAction.NO_OP -> Unit

            GlesSurfaceScaleAction.SET_FIXED_SIZE -> {
                val targetW = surfaceScaleState.appliedFixedWidth
                val targetH = surfaceScaleState.appliedFixedHeight
                holder.setFixedSize(targetW, targetH)
            }

            GlesSurfaceScaleAction.RESTORE_NATIVE -> holder.setSizeFromLayout()
        }
    }

    private fun ensureGlInitialized() {
        if (glInitialized) return
        val isSoftwareRenderer = RenderBackendProbe.isFxaaUnsupportedSoftwareGlRenderer(
            gpuRenderer = glContext.glRenderer,
            buildFingerprint = Build.FINGERPRINT.orEmpty(),
            deviceModel = Build.MODEL.orEmpty(),
            hardware = Build.HARDWARE.orEmpty(),
            product = Build.PRODUCT.orEmpty(),
        )
        val caps = resolveGlesSoftwareRendererCapabilities(
            isSoftwareRenderer = isSoftwareRenderer,
            maxTextureSize = glContext.maxTextureSize,
            deviceTier = deviceTier,
        )
        softwareRendererCaps = caps
        val _ = gpuTimerRing.configure(extensionSupported = glContext.supportsDisjointTimerQuery)
        val es3Pipeline = glContext.isEs3 && caps.allowEs3ShaderPipeline
        legacyBumpCache.configureAnisotropy(glContext.maxTextureAnisotropy)
        splitSpecularGpuCache.configureContext(
            maxTextureSize = glContext.maxTextureSize,
            isEs3 = es3Pipeline,
            maxHardwareAnisotropy = glContext.maxTextureAnisotropy,
        )
        val texCache =
            GlesTextureCache(
                fetcher = textureFetcher,
                isEs3 = es3Pipeline,
                sharedPool = sharedPool,
                maxTextureSize = glContext.maxTextureSize,
                compressionProfile = if (es3Pipeline) glContext.compressionProfile else TextureCompressionProfile.UNCOMPRESSED,
                blockCompressor = NativeTextureCompressor.takeIf { it.isAvailable },
                deviceTier = deviceTier,
                maxTextureAnisotropy = glContext.maxTextureAnisotropy,
                allowGpuMipmapGeneration = caps.allowGpuMipmapGeneration,
            ).also {
                it.budgetBytes = lastResolvedBudget.gpuTextureBudgetBytes
                it.initFallbacks()
                syncAnisotropy(it)
            }
        splitSpecularGpuCache.resize(
            newMaxEntries = lastResolvedBudget.gpuSplitSpecularCacheEntries,
            newMaxBytes = lastResolvedBudget.gpuSplitSpecularCacheBytes,
        )
        val effectiveShadowDetail = if (caps.allowShadowMaps) shadowDetail else 0
        val lib = GlesShaderLibrary(
            preferEs3 = es3Pipeline,
            deviceTier = deviceTier,
            shadowDetail = effectiveShadowDetail,
            allowTerrainPbrArrays = !caps.isSoftwareRenderer,
        ).also {
            if (caps.allowEagerCoreShaderCompile) {
                it.compileCore()
            }
        }
        if (es3Pipeline) {
            uniformBuffers.init()
        }
        val env =
            GlesEnvironmentPasses(
                textures = texCache,
                isEs3 = es3Pipeline,
                deviceTier = deviceTier,
                allowGpuMipmapGeneration = caps.allowGpuMipmapGeneration,
                maxTerrainArrayDimension = caps.maxTerrainArrayDimension,
                allowTerrainPbrArrays = !caps.isSoftwareRenderer,
            ).also {
                it.initGpuResources()
            }
        texCache.collectActiveTextureIds = ::collectActiveTextureIds
        texCache.onAssetTextureUploaded = pendingTextureIndex::recordUploadedTexture
        texCache.onBeforeDestroyTexture = { _, oldGlId, replacementGlId ->
            textureDestroyEpoch++
            val replacementFlipY = replacementGlId?.takeIf { it != 0 }?.let { texCache.isTopDownGlId(it) } ?: false
            val replacementIsSrgb = replacementGlId?.takeIf { it != 0 }?.let { texCache.isSrgbGlId(it) } ?: false
            val replacementWidth = replacementGlId?.takeIf { it != 0 }?.let { texCache.widthOfGlId(it) }
            env.onBeforeDestroyTexture(oldGlId, replacementGlId)
            hudPass?.markTexturesDirty()
            val _ =
                scrubGlesActiveProjectorsOnTextureDestroy(
                    activeProjectors = activeProjectors,
                    buffers = projectorUniformBuffers,
                    oldGlId = oldGlId,
                    replacementGlId = replacementGlId,
                    replacementFlipY = replacementFlipY,
                    replacementWidth = replacementWidth,
                )
            retainedDrawCache.onBeforeDestroyTexture(
                oldGlId = oldGlId,
                replacementGlId = replacementGlId,
                whiteTextureId = texCache.whiteTextureId,
                replacementFlipY = replacementFlipY,
                replacementIsSrgb = replacementIsSrgb,
            )
            val scrubbedDrawItems =
                isBuildingDrawItems &&
                    rebindOrClearDrawItemsTexture(
                        items = scratchDrawItems,
                        oldGlId = oldGlId,
                        replacementGlId = replacementGlId,
                        whiteTextureId = texCache.whiteTextureId,
                        replacementFlipY = replacementFlipY,
                        replacementIsSrgb = replacementIsSrgb,
                    )
            val scrubbedObjectItems =
                isRebuildingObjectDrawItems &&
                    rebindOrClearDrawItemsTexture(
                        items = scratchObjectDrawItems,
                        oldGlId = oldGlId,
                        replacementGlId = replacementGlId,
                        whiteTextureId = texCache.whiteTextureId,
                        replacementFlipY = replacementFlipY,
                        replacementIsSrgb = replacementIsSrgb,
                    )
            if ((scrubbedDrawItems || scrubbedObjectItems) && replacementGlId?.takeIf { it != 0 } == null) {
                retainedDrawCache.invalidate()
            }
        }
        val onAuxiliaryTextureBeforeDestroy: (Int) -> Unit = { oldGlId ->
            retainedDrawCache.onBeforeDestroyTexture(
                oldGlId = oldGlId,
                replacementGlId = null,
                whiteTextureId = texCache.whiteTextureId,
            )
            val scrubbedDrawItems =
                isBuildingDrawItems &&
                    rebindOrClearDrawItemsTexture(
                        items = scratchDrawItems,
                        oldGlId = oldGlId,
                        replacementGlId = null,
                        whiteTextureId = texCache.whiteTextureId,
                    )
            val scrubbedObjectItems =
                isRebuildingObjectDrawItems &&
                    rebindOrClearDrawItemsTexture(
                        items = scratchObjectDrawItems,
                        oldGlId = oldGlId,
                        replacementGlId = null,
                        whiteTextureId = texCache.whiteTextureId,
                    )
            if (scrubbedDrawItems || scrubbedObjectItems) {
                retainedDrawCache.invalidate()
            }
        }
        legacyBumpCache.onBeforeDestroyTexture = onAuxiliaryTextureBeforeDestroy
        splitSpecularGpuCache.onBeforeDestroyTexture = onAuxiliaryTextureBeforeDestroy
        val hud =
            GlesHudPass(
                session = session,
                meshes = meshes,
                sculpts = sculpts,
                textures = texCache,
                isEs3 = es3Pipeline,
                supportsUintIndices = glContext.supportsUintIndices,
                sharedPool = sharedPool,
                lodFactorProvider = { lodFactor },
                geometrySignature = { objectSignature(it, null, 0L) },
                onHudMediaPickProvider = { onHudMediaPick },
                onHudClickActionProvider = { onHudClickAction },
                mediaEnabledProvider = { sharedMediaEnabled },
                cameraModeProvider = { cameraRig.mode },
                showHudsInMouselookProvider = { showHudsInMouselook },
                materialFetcher = materialFetcher,
                legacyMaterialFetcher = legacyMaterialFetcher,
            ).also {
                it.pbrMaterialsEnabled = pbrMaterialsEnabled
                it.setViewport(viewportWidth, viewportHeight)
            }
        val post = GlesPostBloomPass(isEs3 = es3Pipeline).also { it.initGpuResources() }
        val waterRefl = GlesWaterPlanarReflectionPass(
            isEs3 = es3Pipeline,
            gpuMipmapsSupported = softwareRendererCaps.allowGpuMipmapGeneration,
        )
        val localProbePass = GlesLocalProbeCapturePass(isEs3 = es3Pipeline)
        val mirrorPass = GlesPlanarMirrorPass(
            isEs3 = es3Pipeline,
            gpuMipmapsSupported = softwareRendererCaps.allowGpuMipmapGeneration,
        )
        val skyIbl = if (es3Pipeline) {
            GlesSkyIblManager(
                cubemapSize = RenderTierPolicy.forTier(deviceTier).skyCubemapSize,
            ).also { it.initGlResources() }
        } else {
            null
        }
        textures = texCache
        shaders = lib
        envPasses = env
        skyIblManager = skyIbl
        lastAppliedDynamicSkyIbl = null
        lastAllowedDynamicSkyIblRebuild = null
        hudPass = hud
        postBloomPass = post
        waterReflectionPass = waterRefl
        localProbeCapturePass = localProbePass
        planarMirrorPass = mirrorPass
        activeLocalProbeTexId = 0
        activeLocalProbeUniforms = null
        localProbeCrossFade.reset()
        sharedPool.textureStreamer.onTexturePooled = sharedTexturePooledListener
        glInitialized = true
        stats = stats.copy(engineLabel = glContext.engineLabel)
    }

    /**
     * Recover from `EGL_CONTEXT_LOST`: drop all stale GL object handles without issuing `glDelete*`
     * calls against the invalidated context, tear down and recreate the EGL context, re-attach the
     * live [Surface] if valid, and re-initialize GL resources.
     */
    private fun handleContextLost() {
        handleContextLost(attachedSurface?.holder?.surface)
    }

    /**
     * Release all GL-backed caches, callbacks, and subsystem state without issuing any `glDelete*`
     * calls against an invalidated or unavailable EGL context. Shared by [handleContextLost] and
     * [destroy] when EGL context activation fails so both paths cannot drift.
     */
    private fun releaseGlBackedStateWithoutContext() {
        pendingGpuCacheFlush.clear()
        drawn.clear()
        ownedDrawnGeometryTracker.clear()
        frameCounters.reset()
        lastPostPassTelemetry.reset()
        dynamicDrawnIndex.clear()
        pendingTextureIndex.clear()
        readyAttachmentsVersion++
        retainedDrawCache.clear()
        sunShadowSceneMotionDirty = false
        projectorShadowSceneMotionDirty = false
        particleBatches.clear()
        clearGlesActiveProjectors(activeProjectors, projectorUniformBuffers)
        primCache.destroyAll { /* context lost: do not call glDeleteBuffers */ }
        foliageCache.destroyAll { /* context lost: do not call glDeleteBuffers */ }
        meshCache.destroyAll { /* context lost: do not call glDeleteBuffers */ }
        riggedMeshCache.destroyAll { /* context lost: do not call glDeleteBuffers */ }
        sculptCache.destroyAll { /* context lost: do not call glDeleteBuffers */ }
        waterPrimRenderer.resetAfterContextLoss()
        waterPrimSyncCache.markDirty()
        parcelOverlayRenderer.resetAfterContextLoss()
        physicsOverlayRenderer.resetAfterContextLoss()
        textures?.collectActiveTextureIds = null
        textures?.onBeforeDestroyTexture = null
        textures?.onAssetTextureUploaded = null
        legacyBumpCache.onBeforeDestroyTexture = null
        splitSpecularGpuCache.onBeforeDestroyTexture = null
        envPasses?.handleContextLost()
        skyIblManager?.handleContextLost()
        skyIblManager = null
        lastAppliedDynamicSkyIbl = null
        enclosingLocalProbeObj = null
        localProbeAmbiance.reset()
        localProbeCrossFade.reset()
        activeLocalProbeTexId = 0
        activeLocalProbeUniforms = null
        localProbeCapturePass?.resetAfterContextLoss()
        localProbeCapturePass = null
        planarMirrorPass?.resetAfterContextLoss()
        planarMirrorPass = null
        hudPass?.handleContextLost()
        hudPass = null
        hudStreamPollAllowed = false
        hudMediaFrameCreatedThisFrame = false
        postBloomPass = null
        waterReflectionPass?.resetAfterContextLoss()
        waterReflectionPass = null
        reflectionCulling.reset()
        envPasses = null
        textures?.resetAfterContextLoss()
        textures = null
        legacyBumpCache.resetAfterContextLoss()
        splitSpecularGpuCache.resetAfterContextLoss()
        uniformBuffers.resetAfterContextLoss()
        shaders = null
        glInitialized = false
        lastEnvSyncNanos = 0L
        lastInteriorSyncNanos = 0L
        lastStructuralVersion = -1L
        renderScaleController.reset()
        syncAppliedRenderScaleStats(scale = 1.0f, dynamicResActive = false)
        renderScaleDirty = true
        val _ = framePacing.resetOnLifecycleTransition(resetRenderedTimestamp = true, resetLoadState = true)
        presentationPacing.reset()
        lastAppliedMaxBonesSupported = -1
        forceSync = true
        gpuTimerRing.releaseQueries(contextValid = false)
    }

    private fun handleContextLost(recoverySurface: Surface?) {
        releaseGlBackedStateWithoutContext()

        glContext.destroy()
        val surface =
            recoverySurface?.takeIf { it.isValid }
                ?: attachedSurface?.holder?.surface?.takeIf { it.isValid }
        if (surface != null) {
            if (glContext.attachWindowSurface(surface)) {
                ensureGlInitialized()
                surfaceFrameRateApplier.reset()
                vsyncDirty = true
            }
        } else if (glContext.initialize()) {
            ensureGlInitialized()
        }
    }

    /**
     * Recover from `EGL_BAD_SURFACE` / `EGL_BAD_NATIVE_WINDOW`: reset pacing state, detach the
     * broken window surface while keeping the EGL context and GL resources alive on the 1x1
     * pbuffer, and attempt a single immediate re-attachment when the hosted [Surface] is valid.
     */
    private fun handleSurfaceError() {
        val surface = attachedSurface?.holder?.surface?.takeIf { it.isValid }
        val _ = GlesEglErrorPolicy.recoverWindowSurface(
            destroyed = destroyed,
            hasValidSurface = surface != null,
            resetPacing = {
                gpuTimerRing.releaseQueries(
                    contextValid = glContext.isInitialized && (glContext.makeCurrentOffscreen() || glContext.makeCurrentWindow()),
                )
                framePacing.resetPresentedTimestamp()
                presentationPacing.reset()
            },
            detachWindowSurface = { glContext.detachWindowSurface() },
            attachWindowSurface = { glContext.attachWindowSurfaceStatus(checkNotNull(surface)) },
            onRecovered = {
                surfaceFrameRateApplier.reset()
                vsyncDirty = true
            },
            onContextLost = { handleContextLost(surface) },
        )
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

    private fun executeDoFrame(frameTimeNanos: Long) {
        if (!glInitialized) return
        if (!glContext.hasWindowSurface) {
            framePacing.resetPresentedTimestamp()
            presentationPacing.reset()
            if (
                shouldRunHeadlessBackgroundWarmup(
                    backgroundWarmupEnabled = backgroundWarmupEnabled,
                    effectiveBatterySaver = effectiveBatterySaver,
                    hasVisibleAttachedSurface = false,
                    pocketModeEnabled = pocketModeEnabled,
                )
            ) {
                if (lastBackgroundWarmupNanos == 0L ||
                    frameTimeNanos - lastBackgroundWarmupNanos >= BACKGROUND_WARMUP_INTERVAL_NS
                ) {
                    val dt =
                        if (lastBackgroundWarmupNanos == 0L) {
                            0.05f
                        } else {
                            ((frameTimeNanos - lastBackgroundWarmupNanos) / 1e9f).coerceIn(0f, 0.25f)
                        }
                    lastBackgroundWarmupNanos = frameTimeNanos
                    lastFrameNanos = frameTimeNanos
                    when (glContext.makeCurrentOffscreenStatus()) {
                        GlesEglStatus.OK -> {
                            textures?.beginFrame(currentBudget)
                            updateSceneAndCamera(dt, frameTimeNanos)
                        }

                        GlesEglStatus.CONTEXT_LOST -> {
                            handleContextLost()
                        }

                        GlesEglStatus.SURFACE_ERROR, GlesEglStatus.NOT_READY -> Unit
                    }
                }
            } else {
                skipFrameStats.recordIdle()
            }
            return
        }
        lastBackgroundWarmupNanos = 0L

        drainPendingDeviceTier()
        syncVSyncAndDisplayInfo()
        applySurfaceScaleIfNeeded(attachedSurface?.holder)
        val decision = currentVSyncDecision
        val capturingCubemap = cubemapPoseOverride != null
        if (!framePacing.shouldRenderFrame(
                frameTimeNanos = frameTimeNanos,
                capturingCubemap = capturingCubemap,
            )
        ) {
            skipFrameStats.recordSpurious()
            return
        }
        framePacing.lastRenderedFrameNanos = frameTimeNanos
        val dt = if (lastFrameNanos == 0L) 0.016f else ((frameTimeNanos - lastFrameNanos) / 1e9f).coerceIn(0f, 0.1f)
        lastFrameNanos = frameTimeNanos

        val makeCurrentStartNs = System.nanoTime()
        when (val makeCurrentStatus = glContext.makeCurrentWindowStatus()) {
            GlesEglStatus.OK -> Unit

            GlesEglStatus.CONTEXT_LOST -> {
                handleContextLost()
                return
            }

            GlesEglStatus.SURFACE_ERROR -> {
                skipFrameStats.recordDisplayStuffed()
                val skippedResult = recordGlesSurfaceErrorSkippedFrame(
                    status = makeCurrentStatus,
                    framePacing = framePacing,
                    frameTelemetry = frameTelemetry,
                    performanceHintController = performanceHintController,
                    batterySaverEnabled = batterySaverEnabled,
                    thermalPressure = displayPowerMonitor.telemetry.value.powerState.thermalPressure,
                    capturingCubemap = capturingCubemap,
                    targetFps = decision.targetFps,
                    workStartNanos = makeCurrentStartNs,
                    workNanos = (System.nanoTime() - makeCurrentStartNs).coerceAtLeast(0L),
                )
                if (skippedResult != null) {
                    applyPostFrameGovernorResult(skippedResult)
                }
                handleSurfaceError()
                return
            }

            GlesEglStatus.NOT_READY -> {
                skipFrameStats.recordDisplayStuffed()
                val skippedResult = recordGlesSurfaceErrorSkippedFrame(
                    status = makeCurrentStatus,
                    framePacing = framePacing,
                    frameTelemetry = frameTelemetry,
                    performanceHintController = performanceHintController,
                    batterySaverEnabled = batterySaverEnabled,
                    thermalPressure = displayPowerMonitor.telemetry.value.powerState.thermalPressure,
                    capturingCubemap = capturingCubemap,
                    targetFps = decision.targetFps,
                    workStartNanos = makeCurrentStartNs,
                    workNanos = (System.nanoTime() - makeCurrentStartNs).coerceAtLeast(0L),
                )
                if (skippedResult != null) {
                    applyPostFrameGovernorResult(skippedResult)
                }
                framePacing.resetPresentedTimestamp()
                presentationPacing.reset()
                return
            }
        }
        val tex = textures ?: return
        val workStartNs = System.nanoTime()
        frameSyncPhaseNs = 0L
        frameAvatarSkinPhaseNs = 0L
        frameUiPhaseNs = 0L
        pssSampler.requestSampleIfDue(frameTimeNanos)
        tex.beginFrame(currentBudget)
        syncAnisotropy(tex)

        val frameCubemapToken = cubemapCapture.beginFrame()
        activeFrameCubemapToken = frameCubemapToken
        val drainedGpuSampleCount = gpuTimerRing.drainCompleted(
            outDurationsNanos = drainedGpuDurationsScratch,
            nowNanos = workStartNs,
        )
        val pacingGpuExecutionNanos = gpuTimerRing.latestGpuExecutionNanos()
        val telemetry = displayPowerMonitor.telemetry.value
        var swapStartNs = 0L
        var workNanos = 0L
        val swapStatus = app.linkpoint.viewer.world.shared.WorldFrameTrace.frame {
            updateSceneAndCamera(dt, frameTimeNanos)
            val _ = gpuTimerRing.beginFrameQuery()
            try {
                app.linkpoint.viewer.world.shared.WorldFrameTrace.render {
                    renderFrame(frameTimeNanos)
                }
            } finally {
                gpuTimerRing.endFrameQuery()
            }
            val presentationTimeNanos = if (glContext.supportsPresentationTime) {
                presentationPacing.computePresentationTimeNanos(
                    frameTimeNanos = frameTimeNanos,
                    decision = decision,
                    telemetry = telemetry,
                    capturingCubemap = capturingCubemap,
                )
            } else {
                presentationPacing.reset()
                null
            }
            swapStartNs = System.nanoTime()
            workNanos = swapStartNs - workStartNs
            app.linkpoint.viewer.world.shared.WorldFrameTrace.swapAndSubmit {
                glContext.swapBuffersStatus(presentationTimeNanos)
            }
        }
        when (swapStatus) {
            GlesEglStatus.OK -> cubemapCapture.markFrameRendered(frameCubemapToken)

            GlesEglStatus.CONTEXT_LOST -> {
                handleContextLost()
                return
            }

            GlesEglStatus.SURFACE_ERROR -> {
                skipFrameStats.recordDisplayStuffed()
                if (drainedGpuSampleCount > 0) {
                    frameTelemetry.recordGpuDurationSamples(drainedGpuDurationsScratch, drainedGpuSampleCount)
                }
                val skippedResult = recordGlesSurfaceErrorSkippedFrame(
                    status = swapStatus,
                    framePacing = framePacing,
                    frameTelemetry = frameTelemetry,
                    performanceHintController = performanceHintController,
                    batterySaverEnabled = batterySaverEnabled,
                    thermalPressure = telemetry.powerState.thermalPressure,
                    capturingCubemap = capturingCubemap,
                    targetFps = decision.targetFps,
                    workStartNanos = workStartNs,
                    workNanos = workNanos,
                )
                if (skippedResult != null) {
                    applyPostFrameGovernorResult(skippedResult)
                }
                handleSurfaceError()
                return
            }

            GlesEglStatus.NOT_READY -> {
                skipFrameStats.recordDisplayStuffed()
                if (drainedGpuSampleCount > 0) {
                    frameTelemetry.recordGpuDurationSamples(drainedGpuDurationsScratch, drainedGpuSampleCount)
                }
                val skippedResult = recordGlesSurfaceErrorSkippedFrame(
                    status = swapStatus,
                    framePacing = framePacing,
                    frameTelemetry = frameTelemetry,
                    performanceHintController = performanceHintController,
                    batterySaverEnabled = batterySaverEnabled,
                    thermalPressure = telemetry.powerState.thermalPressure,
                    capturingCubemap = capturingCubemap,
                    targetFps = decision.targetFps,
                    workStartNanos = workStartNs,
                    workNanos = workNanos,
                )
                if (skippedResult != null) {
                    applyPostFrameGovernorResult(skippedResult)
                }
                framePacing.resetPresentedTimestamp()
                presentationPacing.reset()
                return
            }
        }
        val swapWaitNanos = (System.nanoTime() - swapStartNs).coerceAtLeast(0L)

        val gpuMem = computeGpuMemoryBreakdown()
        val freshGpuExecutionNanos = gpuTimerRing.consumeFreshGpuExecutionNanos()
        val frameResult = reportGlesFramePacingAndAdpf(
            framePacing = framePacing,
            frameTelemetry = frameTelemetry,
            performanceHintController = performanceHintController,
            frameTimeNanos = frameTimeNanos,
            workStartNanos = workStartNs,
            workNanos = workNanos,
            swapWaitNanos = swapWaitNanos,
            measuredGpuExecutionNanos = pacingGpuExecutionNanos,
            telemetryGpuExecutionNanos = freshGpuExecutionNanos,
            batterySaverEnabled = batterySaverEnabled,
            telemetry = telemetry,
            capturingCubemap = capturingCubemap,
            decision = decision,
            appliedSwapInterval = glContext.appliedSwapInterval,
            syncNanos = frameSyncPhaseNs,
            avatarSkinNanos = frameAvatarSkinPhaseNs,
            uiNanos = frameUiPhaseNs,
            drawCalls = frameCounters.drawCalls,
            triangleCount = frameCounters.triangleCount,
            textureBytes = gpuMem.textureBytes,
            geometryBytes = gpuMem.geometryBytes,
            shadowBufferBytes = gpuMem.passBufferBytes,
            freshGpuExecutionNanos = freshGpuExecutionNanos,
            isSoftwareGlRenderer = softwareRendererCaps.isSoftwareRenderer,
            drainedGpuDurationsNanos = drainedGpuDurationsScratch,
            drainedGpuDurationCount = drainedGpuSampleCount,
        )
        applyPostFrameGovernorResult(frameResult)

        frames++
        val fpsSample = app.linkpoint.viewer.world.shared.FpsWindowRollover.evaluate(
            frames = frames,
            fpsClockNanos = fpsClock,
            frameTimeNanos = frameTimeNanos,
        )
        if (fpsSample != null) {
            publishFrameTelemetryStats(
                frameCount = fpsSample.normalizedFps,
                avgFrameMs = fpsSample.avgFrameMs,
                nowNanos = frameTimeNanos,
                effectiveBatterySaver = effectiveBatterySaver,
                vsyncStatus = decision.statusBadge,
                targetFps = decision.targetFps.roundToInt(),
                tex = tex,
            )
            frames = 0
            fpsClock = frameTimeNanos
        }
    }

    private fun applyPostFrameGovernorResult(
        frameResult: SharedFramePacingCoordinator.FrameCompletionResult,
    ) {
        if (frameResult.vsyncDirty) {
            vsyncDirty = true
        }
        if (frameResult.renderScaleDirty) {
            renderScaleDirty = true
        }
        if (frameResult.budgetTierChanged) {
            forceSync = true
        }
        lastEffectiveMaxAvatarComplexity = WorldRenderOptimization.reconcileEffectiveMaxAvatarComplexity(
            previousEffectiveCeiling = lastEffectiveMaxAvatarComplexity,
            userMaxAvatarComplexity = avatarTracker.maxAvatarComplexity,
            avatarComplexityScale = frameResult.budget.avatarComplexityScale,
            deviceTier = deviceTier,
        ) {
            forceSync = true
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
            texBytesUsed =
            (tex?.textureBytesUsed ?: 0L) +
                (tex?.mediaTextureBytesUsed ?: 0L) +
                splitSpecularGpuCache.estimatedGpuBytes +
                (envPasses?.estimatedGpuTextureBytes ?: 0L),
            gpuTextureEvictions = tex?.gpuTextureEvictions ?: 0L,
            gpuTextureEvictedBytes = tex?.gpuTextureEvictedBytes ?: 0L,
            skipFrameIdleCount = skipFrameStats.idleCount,
            skipFrameSpuriousCount = skipFrameStats.spuriousCount,
            skipFrameDisplayStuffedCount = skipFrameStats.displayStuffedCount,
            skipFrameReclaimMemoryCount = skipFrameStats.reclaimMemoryCount,
        )
    }

    private fun computeGpuMemoryBreakdown(
        out: GlesGpuMemoryBreakdown = gpuMemoryBreakdown,
    ): GlesGpuMemoryBreakdown {
        val tex = textures
        val sharedGeometryBytes =
            primCache.totalEstimatedBytes +
                foliageCache.totalEstimatedBytes +
                meshCache.totalEstimatedBytes +
                riggedMeshCache.totalEstimatedBytes +
                sculptCache.totalEstimatedBytes
        return GlesGpuMemoryBreakdown.populate(
            out = out,
            cachedTextureBytes = tex?.textureBytesUsed ?: 0L,
            mediaTextureBytes = tex?.mediaTextureBytesUsed ?: 0L,
            legacyBumpTextureBytes = legacyBumpCache.estimatedGpuBytes,
            skyIblTextureBytes = skyIblManager?.estimatedGpuBytes ?: 0L,
            splitSpecularTextureBytes = splitSpecularGpuCache.estimatedGpuBytes,
            environmentTextureBytes = envPasses?.estimatedGpuTextureBytes ?: 0L,
            sharedGeometryCacheBytes = sharedGeometryBytes,
            ownedDrawnGeometryBytes = ownedDrawnGeometryTracker.totalBytes,
            environmentGeometryBytes = envPasses?.estimatedGeometryBytes ?: 0L,
            waterPrimGeometryBytes = waterPrimRenderer.estimatedGeometryBytes,
            parcelOverlayGeometryBytes = parcelOverlayRenderer.estimatedGeometryBytes,
            hudGeometryBytes = hudPass?.estimatedGeometryBytes ?: 0L,
            postPassGeometryBytes = postBloomPass?.estimatedGeometryBytes ?: 0L,
            shadowTargetBytes = envPasses?.shadowTargetBytes ?: 0L,
            postTargetBytes = postBloomPass?.allocatedTargetBytes ?: 0L,
            waterReflectionTargetBytes = waterReflectionPass?.allocatedTargetBytes ?: 0L,
            localProbeTargetBytes = localProbeCapturePass?.allocatedTargetBytes ?: 0L,
            planarMirrorTargetBytes = planarMirrorPass?.allocatedTargetBytes ?: 0L,
        )
    }

    private fun updateSceneAndCamera(
        dt: Float,
        nowNanos: Long,
    ) {
        val regionHandle = session.region.value?.handle ?: 0L
        var regionChanged = false
        if (regionHandle != lastRegionHandle) {
            val previousRegion = lastRegionHandle
            lastRegionHandle = regionHandle
            if (previousRegion != 0L) {
                regionChanged = true
                freezeFrameEnabled = false
                envPasses?.resetTerrainForRegionChange()
                enclosingLocalProbeObj = null
                localProbeAmbiance.reset()
                forceSync = true
            }
        }
        val frozen = freezeFrameEnabled
        if (freezeFrameClock.consumeResumeEdge(frozen)) {
            forceSync = true
            retainedDrawCache.invalidate()
        }
        val simDt = freezeFrameClock.advance(dt, frozen)
        if (!frozen) {
            lastSimFrameNanos = nowNanos
        }
        drainPendingDeviceTier()
        drainPendingTrim()
        drainPendingBudget()
        drainPendingGpuCacheFlush()
        textures?.let {
            if (drainAndUploadGlesMediaFrames(session, it, retainedDrawCache)) {
                hudMediaFrameCreatedThisFrame = true
                hudPass?.markTexturesDirty()
            }
        }
        val selfId = session.selfId
        val selfAv = selfId?.let { session.scene.findByFullId(it)?.takeIf { o -> o.isAvatar } }
        ownLocalId = selfAv?.localId
        val selfTransform = selfAv?.let { session.scene.interpolatedWorldTransform(it, nowNanos) }
        if (!frozen) {
            if (selfTransform != null) {
                val pos = selfTransform.first
                targetX = pos.x
                targetY = pos.y
                targetZ = pos.z
            } else if (selfAv == null) {
                session.agentPosition.value?.let { rp ->
                    targetX = rp.x
                    targetY = rp.y
                    targetZ = rp.z
                }
            }
        }
        cameraRig.applyDistanceLimits(
            minMeters = session.rlva.minCameraDistanceMeters(),
            maxMeters = session.rlva.maxCameraDistanceMeters(),
            allowCameraUnlock = session.rlva.canUnlockCamera(),
        )
        val seatTransform = cameraRig.updateSitFrame(
            scene = session.scene,
            fallbackParentLocalId = selfAv?.parentId ?: 0L,
            nowNanos = nowNanos,
        )
        cameraRig.updateFocusTargetPosition(session.scene, nowNanos)
        val avatarPos = Vec3(targetX, targetY, targetZ)
        val eyeHeight = avatarTracker.eyeOffsetZ(selfAv, session.scene, session.isSeated.value)
        lastAvatarEyeHeight = eyeHeight
        val avatarHeadingRad = if (seatTransform != null) {
            CameraRig.yawFromRotation(selfTransform?.second ?: seatTransform.second, session.bodyYawRadians)
        } else {
            session.bodyYawRadians
        }
        cameraRig.stepFollowCam(
            dtSeconds = dt,
            avatarPos = avatarPos,
            avatarEyeHeight = eyeHeight,
            avatarHeadingRad = avatarHeadingRad,
        )
        val _ = cameraRig.stepCameraRail(dt)
        val pose = cameraRig.resolveMono(avatarPos, avatarEyeHeight = eyeHeight)
        lastCameraPose = pose
        camPos[0] = pose.eye.x
        camPos[1] = pose.eye.y
        camPos[2] = pose.eye.z
        onCameraPoseUpdated?.invoke(pose)
        onSpatialPoseUpdated?.invoke(pose, avatarPos)

        val stereoActiveForFrame = isEffectiveStereoPreviewActive()
        val stereoEyesForFrame = if (stereoActiveForFrame) {
            cameraRig.resolveStereoEyes(
                avatarPos,
                avatarEyeHeight = lastAvatarEyeHeight,
                headTrackingPaused = stereoHeadTrackingPaused,
            )
        } else {
            null
        }
        if (stereoEyesForFrame != null) {
            lastStereoEyes = stereoEyesForFrame
        }
        val activeCubemapPose = activeFrameCubemapToken.pose
        val activePose = activeCubemapPose ?: pose
        frustumCuller =
            if (activeCubemapPose != null) {
                CubemapCaptureCoordinator.buildCubemapFrustumCuller(
                    cubemapPose = activeCubemapPose,
                    near = CAMERA_NEAR,
                    far = effectiveDrawDistanceMeters(),
                )
            } else if (stereoEyesForFrame != null) {
                val halfW = viewportWidth / 2
                val stereoAspect = halfW.toFloat() / viewportHeight.coerceAtLeast(1)
                val (leftEye, rightEye) = stereoEyesForFrame
                FrustumCuller.fromStereoEyes(
                    leftEye = leftEye.copy(fovYDegrees = fovDegrees),
                    rightEye = rightEye.copy(fovYDegrees = fovDegrees),
                    stereoAspect = stereoAspect,
                    near = CAMERA_NEAR,
                    far = effectiveDrawDistanceMeters(),
                )
            } else {
                FrustumCuller.fromCamera(
                    pose = pose.copy(fovYDegrees = fovDegrees),
                    aspect = aspect.coerceAtLeast(0.1f),
                    near = CAMERA_NEAR,
                    far = effectiveDrawDistanceMeters(),
                )
            }

        val region = session.region.value
        val waterHeight = region?.waterHeight ?: 20f
        val enclosingProbe = ReflectionProbeEvaluator.findEnclosingProbe(
            session.scene,
            camPos[0],
            camPos[1],
            camPos[2],
            includeMirrors = false,
            previousProbeLocalId = enclosingLocalProbeObj?.localId,
            hysteresisMeters = ReflectionProbeEvaluator.DEFAULT_HYSTERESIS_METERS,
        )
        enclosingLocalProbeObj = enclosingProbe
        val _ = localProbeAmbiance.update(enclosingProbe, dt)
        lastFrameDtSeconds = dt

        val syncFilter = resolveEffectiveGlesRenderFilter(renderDebugFilter, cinematicLook.isolateSelfOnly, selfAv?.localId)
        val allowPostSync = softwareRendererCaps.allowOffscreenPostProcessing &&
            isGlesOptionalPostAllowed(
                batterySaverEnabled = effectiveBatterySaver,
                deviceTier = deviceTier,
                allowOptionalPostFx = currentBudget.allowOptionalPostFx,
                gpuOverloaded = framePacing.isGpuOverloaded,
                thermalThrottling = isThermalThrottling,
            )
        val drawDistSync = effectiveDrawDistanceMeters()
        val safeAspectSync = aspect.coerceAtLeast(0.1f)
        val reflEligible = GlesWaterPlanarReflectionPass.shouldRenderPlanarReflection(useEs3Pipeline, postBloomPass?.isFboBroken == true || waterReflectionPass?.isBroken == true, allowPostSync, pictureInPictureMode, stereoActiveForFrame, activeCubemapPose != null, syncFilter.showWater, syncFilter.isolatedLocalId, camPos[2], waterHeight)
        reflectionCulling.updateFrustum(reflEligible, pose, fovDegrees, safeAspectSync, CAMERA_NEAR, drawDistSync, waterHeight)
        val localProbePass = localProbeCapturePass
        val localProbeEligible = localProbePass != null && GlesLocalProbeCapturePass.shouldRunLocalProbeCapture(
            isEs3 = useEs3Pipeline,
            fboBroken = postBloomPass?.isFboBroken == true || localProbePass.isBroken,
            optionalPostAllowed = allowPostSync,
            dynamicSkyIbl = dynamicSkyIbl,
            pictureInPictureMode = pictureInPictureMode,
            stereoPreviewEnabled = stereoActiveForFrame,
            cubemapOverrideActive = activeCubemapPose != null,
            isolatedLocalId = syncFilter.isolatedLocalId,
            deviceTier = deviceTier,
            allowLocalProbeCaptureBudget = currentBudget.allowLocalProbeCapture,
        )
        val localProbeWillCaptureFace = localProbeEligible && localProbePass.willCaptureFace(
            probeLocalId = enclosingProbe?.localId,
            probe = enclosingProbe?.reflectionProbe,
            structuralVersion = session.scene.structuralVersion,
            moderateLoad = currentBudget.tier != AdaptiveFrameGovernor.BudgetTier.FULL,
            allowCapture = true,
            allowDynamicRecapture = !effectiveBatterySaver,
        )
        val enclosingProbeTransform = if (localProbeWillCaptureFace && enclosingProbe != null) {
            session.scene.worldTransform(enclosingProbe)
        } else {
            null
        }
        reflectionCulling.updateLocalProbeVolume(
            eligible = localProbeWillCaptureFace,
            probeLocalId = enclosingProbe?.localId,
            probeCenter = enclosingProbeTransform?.first,
            probeScale = enclosingProbe?.scale,
            drawDistanceMeters = drawDistSync,
        )
        val mirrorEligible = planarMirrorPass != null && GlesPlanarMirrorPass.shouldRenderPlanarMirror(
            isEs3 = useEs3Pipeline,
            fboBroken = postBloomPass?.isFboBroken == true || planarMirrorPass?.isBroken == true,
            optionalPostAllowed = allowPostSync,
            pictureInPictureMode = pictureInPictureMode,
            stereoPreviewEnabled = stereoActiveForFrame,
            cubemapOverrideActive = activeCubemapPose != null,
            isolatedLocalId = syncFilter.isolatedLocalId,
            hasReflectionProbes = session.scene.hasReflectionProbes,
            deviceTier = deviceTier,
            allowPlanarMirrorsBudget = currentBudget.allowPlanarMirrors,
        )
        val visibleMirrorForSync = if (mirrorEligible) {
            PlanarMirrorMath.findNearestVisibleMirror(
                scene = session.scene,
                cameraEye = pose.eye,
                drawDistanceMeters = drawDistSync,
                culler = frustumCuller,
            )
        } else {
            null
        }
        reflectionCulling.updatePlanarMirrorFrustum(
            eligible = mirrorEligible,
            mirror = visibleMirrorForSync,
            pose = pose,
            fovDegrees = fovDegrees,
            safeAspect = safeAspectSync,
            near = CAMERA_NEAR,
            farDist = drawDistSync,
        )
        val currentBounceLevel = bounceLightLevel
        val currentAdaptiveExposure = adaptiveExposureEnabled
        val currentLook = cinematicLook
        val currentPhototoolsExposureOverride = CinematicLook.hasPhototoolsExposureOverride(currentLook)
        val envSynced =
            nowNanos - lastEnvSyncNanos > 500_000_000L ||
                currentBounceLevel != lastSyncedBounceLightLevel ||
                currentAdaptiveExposure != lastSyncedAdaptiveExposureEnabled ||
                currentPhototoolsExposureOverride != lastSyncedPhototoolsExposureOverride
        if (envSynced) {
            val interiorDt = if (lastInteriorSyncNanos == 0L) {
                1f
            } else {
                ((nowNanos - lastInteriorSyncNanos) / 1e9).toFloat()
            }
            lastEnvSyncNanos = nowNanos
            lastInteriorSyncNanos = nowNanos
            lastSyncedBounceLightLevel = currentBounceLevel
            lastSyncedAdaptiveExposureEnabled = currentAdaptiveExposure
            lastSyncedPhototoolsExposureOverride = currentPhototoolsExposureOverride
            latestEnvSample = session.environment.value.sample(System.currentTimeMillis() / 1000.0)
            envPasses?.updateEnvironment(latestEnvSample, waterHeight, camPos, lighting)
            lighting.lightColor.copyInto(baseSunLightColor, destinationOffset = 0, startIndex = 0, endIndex = 3)
            adaptiveExposureEv = syncGlesInteriorLighting(
                lighting = lighting,
                bounceLight = bounceLight,
                adaptiveExposure = adaptiveExposure,
                bounceLightLevel = currentBounceLevel,
                adaptiveExposureEnabled = currentAdaptiveExposure,
                dtSeconds = interiorDt,
                sky = latestEnvSample.sky,
                look = currentLook,
            )
        }
        val dynamicIblFlag = dynamicSkyIbl
        val allowDynamicIblRebuild = shouldAllowGlesDynamicSkyIblRebuild(
            dynamicSkyIbl = dynamicIblFlag,
            batterySaverEnabled = effectiveBatterySaver,
            budgetAllowsDynamicIblRebuilds = currentBudget.allowDynamicIblRebuilds,
            isGpuOverloaded = framePacing.isGpuOverloaded,
        )
        if (envSynced ||
            lastAppliedDynamicSkyIbl != dynamicIblFlag ||
            lastAllowedDynamicSkyIblRebuild != allowDynamicIblRebuild
        ) {
            lastAppliedDynamicSkyIbl = dynamicIblFlag
            lastAllowedDynamicSkyIblRebuild = allowDynamicIblRebuild
            skyIblManager?.syncEnvironment(
                sample = latestEnvSample,
                ambient = lighting.ambient,
                dynamicEnabled = dynamicIblFlag,
                allowRebuild = allowDynamicIblRebuild,
            )
        }
        val _ = skyIblManager?.pollAndUpload(allowDynamicUpload = allowDynamicIblRebuild)
        val rippleConfig = resolveGlesWaterRippleConfig(
            deviceTier = deviceTier,
            presetLevel = currentGraphicsPreset().level,
            batterySaverEnabled = effectiveBatterySaver,
            thermalThrottling = displayPowerMonitor.telemetry.value.powerState.thermalThrottling,
            appliedThermalTier = appliedThermalTier,
            budgetTier = currentBudget.tier,
            showWater = syncFilter.showWater,
            isolatedLocalId = syncFilter.isolatedLocalId,
        )
        if (!frozen || !rippleConfig.enabled) {
            envPasses?.updateWaterRipples(
                avatarX = avatarPos.x,
                avatarY = avatarPos.y,
                avatarZ = avatarPos.z,
                waterHeight = waterHeight,
                dtSeconds = dt,
                config = rippleConfig,
            )
        }
        if (!frozen) {
            evaluateWeatherForFrame(pose.eye, waterHeight, nowNanos, elapsedSeconds)
        }
        latestAuroraFrame =
            AuroraAtmosphere.evaluate(
                sample = latestEnvSample,
                cameraPose = pose.copy(fovYDegrees = fovDegrees),
                aspectRatio = aspect,
                waterHeight = waterHeight,
                timeSeconds = elapsedSeconds,
                settings = auroraSettings,
                glowEnabled = glowOn,
            )
        if (region != null) {
            val es3Pipeline = useEs3Pipeline
            val minTerrainStep =
                if (envPasses?.useTerrainPbrArrays == true) {
                    TerrainLodPolicy.STEP_FULL
                } else {
                    TerrainLodPolicy.STEP_MEDIUM
                }
            val maxTerrainChunksPerFrame =
                minOf(
                    GlesTerrainChunkUpdater.resolveMaxChunksPerFrame(
                        deviceTier = deviceTier,
                        isEs3 = es3Pipeline,
                        budgetTier = currentBudget.tier,
                        batterySaverEnabled = effectiveBatterySaver,
                    ),
                    softwareRendererCaps.maxTerrainChunksPerFrame,
                )
            val terrainPbrEnabled = resolveTerrainPbrEnabled(
                pbrMaterialsEnabled = pbrMaterialsEnabled,
                allowSecondaryMaterialMaps = currentBudget.allowSecondaryMaterialMaps,
                batterySaverEnabled = effectiveBatterySaver,
            )
            val activePreset = currentGraphicsPreset()
            val terrainTriplanar = es3Pipeline &&
                softwareRendererCaps.allowOffscreenPostProcessing &&
                !effectiveBatterySaver &&
                currentBudget.tier == AdaptiveFrameGovernor.BudgetTier.FULL &&
                activePreset.level >= GraphicsPreset.HIGH.level
            val triplanarFadeStart = if (terrainTriplanar) activePreset.terrainTriplanarFadeStartMeters else 0f
            val triplanarFadeEnd = if (terrainTriplanar) activePreset.terrainTriplanarFadeEndMeters else 0f
            envPasses?.updateTerrain(
                session.heightmap,
                region.terrain,
                region.gridX,
                region.gridY,
                nowNanos,
                step = minTerrainStep,
                requestMaterial = if (pbrMaterialsEnabled) requestTerrainMaterial else null,
                peekMaterial = if (pbrMaterialsEnabled) peekTerrainMaterial else null,
                pbrEnabled = terrainPbrEnabled,
                textureCapabilityUrl = session.capabilities.value["GetTexture"],
                useTriplanar = terrainTriplanar,
                triplanarFadeStartMeters = triplanarFadeStart,
                triplanarFadeEndMeters = triplanarFadeEnd,
                maxChunksPerFrame = maxTerrainChunksPerFrame,
                camX = camPos[0],
                camY = camPos[1],
                camZ = camPos[2],
                effectiveLodFactor = effectiveWorldLodFactor(lodFactor, currentBudget.lodScaleMultiplier),
                budgetTier = currentBudget.tier,
                minStep = minTerrainStep,
            )
        }

        val frameSkinDistances = if (!frozen) resolveAvatarSkinDistances() else null
        if (frameSkinDistances != null) {
            val avatarPoseStartNs = System.nanoTime()
            val effectiveMaxArc = effectiveMaxAvatarComplexity()
            lastEffectiveMaxAvatarComplexity = effectiveMaxArc
            val crowdBudget = SharedCrowdBudgetPolicy.resolve(
                tierPolicy = RenderTierPolicy.forTier(deviceTier),
                budget = currentBudget,
            )
            SharedAvatarPoseCoordinator.populateAnimeshCullRadii(
                animatedIds = animatedDrawnIds,
                outRadii = animeshCullRadii,
                lookupDrawn = { drawn[it] },
                isRiggedAnimesh = { it.isAnimesh && it.riggedSkin != null },
                animeshRootIdOf = { d, localId -> d.animeshRootLocalId ?: localId },
                posedCullRadiusOf = { it.posedCullRadius },
            )
            avatarTracker.updatePoses(
                scene = session.scene,
                dt = simDt,
                nowNanos = nowNanos,
                ownAvatarId = selfId,
                cameraPos = activePose.eye,
                readyAttachmentIds = drawn.keys,
                readyAttachmentsVersion = readyAttachmentsVersion,
                materialVersion = materialFetcher?.completionVersion ?: 0L,
                baseColorResolver = ::resolveBaseColorNoFetch,
                pbrFaceVisibleResolver = ::isPbrFaceVisibleNoFetch,
                triangleLookup = attachmentTriangleLookup,
                meshDecodeVersion = meshes.decodeCompletionVersion,
                frustumCuller = frustumCuller,
                batterySaverEnabled = effectiveBatterySaver,
                governorTier = currentBudget.tier,
                maxSkinDistanceMeters = frameSkinDistances.activeDistanceMeters(
                    gpuSkinningEnabled && useEs3Pipeline && glContext.supportsHardwareSkinning,
                ),
                nameLookup = attachmentNameLookup,
                effectiveMaxAvatarComplexity = effectiveMaxArc,
                faceCountLookup = attachmentFaceCountLookup,
                isRiggedLookup = attachmentIsRiggedLookup,
                maxNonImpostorAvatars = crowdBudget.maxNonImpostorAvatars,
                maxActiveWorldAnimesh = crowdBudget.maxActiveWorldAnimesh,
                exemptMaxAvatarComplexity = crowdBudget.exemptMaxAvatarComplexity,
                maxMorphedRemoteAvatars = crowdBudget.maxMorphedRemoteAvatars,
                avatarMorphMaxDistanceMeters = crowdBudget.avatarMorphMaxDistanceMeters,
                animeshCullRadiusLookup = if (animeshCullRadii.isEmpty()) null else animeshCullRadiusLookup,
            )
            frameAvatarSkinPhaseNs += (System.nanoTime() - avatarPoseStartNs).coerceAtLeast(0L)
        }

        val syncStartNs = System.nanoTime()
        val structuralVer = session.scene.structuralVersion
        val motionBatch = session.scene.drainMotionDirty(SceneStore.MotionConsumer.GLES)
        hudPass?.recordMotionDirty(motionBatch)
        waterPrimSyncCache.noteMotionDirty(motionBatch.localIds, motionBatch.overflowed)
        if (motionBatch.overflowed) {
            forceSync = true
            sunShadowSceneMotionDirty = true
            projectorShadowSceneMotionDirty = true
        }
        if (lastAppliedMaxBonesSupported >= 0 && shaders?.maxBonesForRiggedMesh() != lastAppliedMaxBonesSupported) {
            forceSync = true
        }
        val isMouselookNow = cameraRig.mode == CameraMode.MOUSELOOK
        mouselookSelfVisibilitySnapshot = MouselookSelfVisibilitySnapshot.resolve(
            scene = session.scene,
            isMouselook = isMouselookNow,
            visibility = renderDebugFilter.mouselookSelfVisibility,
            selfLocalId = selfAv?.localId,
            selfAvatarId = session.selfId,
            isHeadRiggedMesh = meshes::peekIsHeadRigged,
            previous = mouselookSelfVisibilitySnapshot,
        )
        val _ = hudControls.syncHudVisibilityIfChanged()
        if (isMouselookNow != lastSyncedMouselook &&
            renderDebugFilter.mouselookSelfVisibility != MouselookSelfVisibility.SHOW_ALL
        ) {
            forceSync = true
            retainedDrawCache.invalidate()
        }
        val shouldRunSceneSync =
            forceSync ||
                cubemapCapture.needsSceneSync(activeFrameCubemapToken) ||
                structuralVer != lastStructuralVersion ||
                nowNanos - lastSyncNanos > 200_000_000L
        hudStreamPollAllowed = shouldRunSceneSync
        glesTraceSection("Linkpoint.SceneSync") {
            if (shouldRunSceneSync) {
                lastStructuralVersion = structuralVer
                lastSyncNanos = nowNanos
                forceSync = false
                syncSceneObjects(selfAv?.localId, nowNanos)
                if (!frozen && patchActiveMovingTransforms(nowNanos)) {
                    sunShadowSceneMotionDirty = true
                    projectorShadowSceneMotionDirty = true
                }
                val hudSyncStartNs = System.nanoTime()
                glesTraceSection("Linkpoint.HudSync") { updateWornHuds() }
                frameUiPhaseNs += (System.nanoTime() - hudSyncStartNs).coerceAtLeast(0L)
                syncLights(activePose.eye)
                syncWaterPrims(nowNanos / 1_000_000L)
                if (regionChanged) {
                    evictInactiveCachesOnRegionChange()
                }
            } else {
                if (!frozen) {
                    if (motionBatch.localIds.isNotEmpty()) {
                        if (patchMovedDrawnTransforms(motionBatch.localIds, nowNanos)) {
                            sunShadowSceneMotionDirty = true
                            projectorShadowSceneMotionDirty = true
                        }
                    }
                    if (patchActiveMovingTransforms(nowNanos, skipIds = motionBatch.localIds)) {
                        sunShadowSceneMotionDirty = true
                        projectorShadowSceneMotionDirty = true
                    }
                }
                scheduleBackgroundCullingIfStale(selfAv?.localId)
                if (!currentBudget.predictivePreloadsAllowed) {
                    predictivePreloadCoordinator.clearAll()
                } else if (nowNanos - predictivePreloadCoordinator.lastScheduleNanos >= PREDICTIVE_PRELOAD_SCHEDULE_INTERVAL_NS) {
                    textures?.let { schedulePredictiveTexturePreloadAsync(it, nowNanos) }
                }
            }
        }
        frameSyncPhaseNs += (System.nanoTime() - syncStartNs).coerceAtLeast(0L)

        if (frameSkinDistances != null) {
            val dynGeoStartNs = System.nanoTime()
            app.linkpoint.core.diagnostics.CoreTrace.section("Linkpoint.AvatarSkin") { stepDynamicGeometry(simDt, nowNanos, frameSkinDistances) }
            frameAvatarSkinPhaseNs += (System.nanoTime() - dynGeoStartNs).coerceAtLeast(0L)
            stepParticles(simDt)
        }
        val labelsStartNs = System.nanoTime()
        val labelEffectsBudget = resolveEffectsBudget()
        lastSelfAvatarLocalId = selfAv?.localId
        glesTraceSection("Linkpoint.ProjectedLabels") {
            projectedLabels.update(
                session = session,
                pose = pose,
                fovDegrees = fovDegrees,
                nearPlane = CAMERA_NEAR,
                farPlane = effectiveDrawDistanceMeters(),
                selfLocalId = selfAv?.localId,
                viewportWidth = viewportWidth,
                viewportHeight = viewportHeight,
                nowNanos = nowNanos,
                destroyed = destroyed,
                cubemapPoseOverride = cubemapPoseOverride,
                stereoPreviewEnabled = stereoPreviewEnabled,
                lastStereoEyes = lastStereoEyes,
                derenderedIds = assetBlacklist.objectAndAvatarIds,
                hudHoverLabelsProvider = {
                    hudPass?.projectedHoverLabels(effectiveVisibleHudIds, ::hudTransformFor, viewportWidth, viewportHeight).orEmpty()
                },
                avatarPoseProvider = { avatarTracker.poseFor(it) },
                hideSelfAttachments = isMouselookNow && renderDebugFilter.hideSelfInMouselook,
                hideSelfHeadOnly = isMouselookNow &&
                    renderDebugFilter.mouselookSelfVisibility == MouselookSelfVisibility.HIDE_HEAD_ONLY,
                minUpdateIntervalNanos = labelEffectsBudget.worldLabelUpdateIntervalNs,
                maxLabels = labelEffectsBudget.maxVisibleWorldLabels,
                maxScriptErrorBadges = labelEffectsBudget.maxVisibleScriptErrorBadges,
                maxDistanceMeters = labelEffectsBudget.maxWorldLabelDistanceMeters,
                positionChangeThresholdPx = labelEffectsBudget.worldLabelPositionThresholdPx,
                mouselookSelfVisibility = mouselookSelfVisibilitySnapshot,
                avatarComplexityProvider = { avatarTracker.complexityReportForLocalId(it) },
                maxAvatarComplexity = avatarTracker.maxAvatarComplexity,
                isRiggedProvider = pickingSupport::isRiggedMeshObject,
                riggedHalfExtentsProvider = pickingSupport::riggedHalfExtentsForObject,
            )
            gizmoController.updateFrame(
                pose = pose,
                fovDegrees = fovDegrees,
                nearPlane = CAMERA_NEAR,
                farPlane = effectiveDrawDistanceMeters(),
                viewportWidth = viewportWidth,
                viewportHeight = viewportHeight,
                nowNanos = nowNanos,
                destroyed = destroyed,
                cubemapPoseOverride = cubemapPoseOverride,
                stereoPreviewEnabled = stereoPreviewEnabled,
                lastStereoEyes = lastStereoEyes,
            )
        }
        frameUiPhaseNs += (System.nanoTime() - labelsStartNs).coerceAtLeast(0L)
    }

    /**
     * Fast-path O(k) transform patch for objects that received texture-free `ObjectChange.Motion`
     * updates without bumping [SceneStore.structuralVersion]. Updates `d.tx` in place (shared with
     * cached [GlesDrawItem.modelMatrix]), requests an in-place transparent re-sort when a moved
     * object has transparent faces, and triggers a full [retainedDrawCache] invalidation only when
     * mesh LOD changes.
     */
    private fun patchMovedDrawnTransforms(movedIds: LongArray, nowNanos: Long, skipIds: LongArray? = null): Boolean {
        var invalidateDrawCache = false
        var resortTransparentDrawCache = false
        var anyDrawnMoved = false
        val effectiveLodFactor = (lodFactor * currentBudget.lodScaleMultiplier).coerceAtLeast(0.25f)
        for (i in movedIds.indices) {
            val localId = movedIds[i]
            if (skipIds != null && skipIds.isNotEmpty() && localId in skipIds) continue
            val d = drawn[localId] ?: continue
            val o = session.scene.get(localId) ?: continue
            val ownerAv = d.ownerAvatarLocalId?.let { session.scene.get(it) }
            val attachRoot = if (ownerAv != null) session.scene.attachmentRoot(o) else null
            val rawWt = if (ownerAv != null && attachRoot != null) {
                session.scene.interpolatedWorldTransform(ownerAv, nowNanos)
            } else {
                session.scene.interpolatedWorldTransform(o, nowNanos)
            } ?: continue
            val wt = when {
                ownerAv != null && attachRoot != null -> avatarTracker.applySpatialOffset(
                    avatarFullId = ownerAv.fullId,
                    worldPos = rawWt.first,
                    worldRot = rawWt.second,
                    isSelf = ownerAv.fullId != null && ownerAv.fullId == session.selfId,
                )

                o.isAvatar -> avatarTracker.applySpatialOffset(
                    avatarFullId = o.fullId,
                    worldPos = rawWt.first,
                    worldRot = rawWt.second,
                    isSelf = o.fullId != null && o.fullId == session.selfId,
                )

                else -> rawWt
            }
            updateObjectTransform(d, o, wt.first, wt.second, ownerAv, attachRoot, nowNanos = nowNanos)
            anyDrawnMoved = true
            if (d.hasTransparentFace) {
                resortTransparentDrawCache = true
            }
            if (!o.isAvatar && (o.pcode == PCode.PRIM || PCode.isFoliage(o.pcode)) && d.meshLod != null) {
                val dx = wt.first.x - camPos[0]
                val dy = wt.first.y - camPos[1]
                val dz = wt.first.z - camPos[2]
                val dist = sqrt(dx * dx + dy * dy + dz * dz)
                val rawRad = maxOf(abs(o.scale.x), abs(o.scale.y), abs(o.scale.z), 0.5f)
                val rad = if (ownerAv != null) maxOf(rawRad, AVATAR_ATTACHMENT_MIN_RADIUS) else rawRad
                val desiredLod = MeshLod.selectLodName(dist, rad, effectiveLodFactor, currentLod = d.meshLod)
                if (desiredLod != d.meshLod) {
                    forceSync = true
                    invalidateDrawCache = true
                }
            }
        }
        if (invalidateDrawCache) {
            retainedDrawCache.invalidate()
        } else if (resortTransparentDrawCache) {
            retainedDrawCache.invalidateTransparentSort()
        }
        return anyDrawnMoved
    }

    private fun patchActiveMovingTransforms(nowNanos: Long, skipIds: LongArray? = null): Boolean {
        val activeIds = session.scene.activeMovingLocalIds(nowNanos)
        if (activeIds.isNotEmpty()) {
            return patchMovedDrawnTransforms(activeIds, nowNanos, skipIds = skipIds)
        }
        return false
    }

    private fun currentGraphicsPreset(): GraphicsPreset = GraphicsPreset.byLevel(
        WorldRenderOptimization.nearestPresetLevel(
            GraphicsQualitySnapshot(
                drawDistanceMeters = drawDistanceMeters,
                maxDrawnObjects = maxDrawnObjects,
                lodFactor = lodFactor,
                dynamicResolutionEnabled = dynamicResolutionEnabled,
                shadowDetail = shadowDetail,
                shadowResolutionScale = shadowResolutionScale,
                glowOn = glowOn,
                bounceLightLevel = bounceLightLevel,
                adaptiveExposure = adaptiveExposureEnabled,
                dynamicSkyIbl = dynamicSkyIbl,
                gpuSkinningEnabled = gpuSkinningEnabled,
                vramBudgetMb = lastResolvedBudget.vramBudgetMb,
                maxAvatarComplexity = avatarTracker.maxAvatarComplexity,
                avatarPhysicsDetail = avatarTracker.avatarPhysicsDetail,
                antiAliasingMode = antiAliasingMode,
                ssaoQuality = ssaoQuality,
                ssrEnabled = ssrEnabled,
                maxTextureDimension = textureFetcher.maxDimension.takeIf { it > 0 }
                    ?: WorldRenderOptimization.DEFAULT_MAX_TEXTURE_DIMENSION,
            ),
        ),
    )

    private fun syncAnisotropy(tex: GlesTextureCache) {
        val powerState = displayPowerMonitor.telemetry.value.powerState
        val targetAnisotropy = WorldRenderOptimization.resolveAnisotropyLevel(
            preset = currentGraphicsPreset(),
            batterySaverEnabled = effectiveBatterySaver,
            thermalTier = powerState.thermalTier,
            thermalThrottling = powerState.thermalThrottling,
            deviceTier = deviceTier,
            conserveMode = currentBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            gpuOverloaded = framePacing.isGpuOverloaded,
        )
        val _ = tex.setAnisotropy(targetAnisotropy)
        val _ = legacyBumpCache.setAnisotropy(targetAnisotropy)
        val _ = splitSpecularGpuCache.setAnisotropy(targetAnisotropy)
    }

    private fun resolveEffectsBudget(): ResolvedEffectsBudget = SharedEffectsBudgetResolver.resolve(
        preset = currentGraphicsPreset(),
        deviceTier = deviceTier,
        drawDistanceMeters = drawDistanceMeters,
        governorBudget = currentBudget,
        batterySaverEnabled = effectiveBatterySaver,
        thermalPressure = displayPowerMonitor.telemetry.value.powerState.thermalPressure,
        baseWeatherShelterCheckIntervalNs = WEATHER_SHELTER_CHECK_INTERVAL_NS,
    )

    internal fun evaluateWeatherForFrame(
        cameraEye: Vec3,
        waterHeight: Float,
        nowNanos: Long,
        timeSeconds: Float,
    ): WeatherFrame {
        val effectsBudget = resolveEffectsBudget()
        val wSettings = weatherSettings
        val effectiveFilter =
            resolveEffectiveGlesRenderFilter(renderDebugFilter, cinematicLook.isolateSelfOnly, ownLocalId)
        val allowWeatherEffects = effectiveFilter.showSky &&
            !cinematicLook.studioBackdrop.overridesWorldSky &&
            effectsBudget.allowWeather
        val weatherActiveSetting = allowWeatherEffects &&
            wSettings.precipitationKind != PrecipitationKind.NONE &&
            wSettings.intensity > 0.01f
        if (weatherActiveSetting &&
            effectsBudget.allowWeatherShelterQuery &&
            wSettings.shelterCullingEnabled &&
            nowNanos - lastWeatherShelterCheckNs > effectsBudget.weatherShelterCheckIntervalNs
        ) {
            lastWeatherShelterCheckNs = nowNanos
            val nearbyForShelter = ArrayList<SimObject>(64)
            session.scene.queryVisibleWorldObjects(
                camX = cameraEye.x,
                camY = cameraEye.y,
                camZ = cameraEye.z,
                maxDistanceMeters = 36f,
                culler = null,
                outObjects = nearbyForShelter,
            )
            cachedWeatherSheltered = WeatherEngine.isCameraSheltered(cameraEye, nearbyForShelter, waterHeight)
        } else if (!weatherActiveSetting || !effectsBudget.allowWeatherShelterQuery || !wSettings.shelterCullingEnabled) {
            cachedWeatherSheltered = false
        }
        val weatherFrame =
            WeatherEngine.evaluate(
                settings = wSettings,
                cameraEye = cameraEye,
                waterHeight = waterHeight,
                timeSeconds = timeSeconds,
                overheadRoofDetected = cachedWeatherSheltered,
            )
        latestWeatherFrame = weatherFrame
        val lightningFlash = if (allowWeatherEffects) weatherFrame.lightningFlashIntensity else 0f
        modulateSunLightForLightning(baseSunLightColor, lightningFlash, modulatedSunLightColor)
        lighting.lightColor = modulatedSunLightColor
        return weatherFrame
    }

    private fun scheduleBackgroundCullingIfStale(selfLocalId: Long?) {
        if (destroyed) return
        val cullingParams = CubemapCaptureCoordinator.resolveCullingParams(
            cubemapOverride = activeFrameCubemapToken.pose,
            monoPose = lastCameraPose,
            monoCamPos = Vec3(camPos[0], camPos[1], camPos[2]),
            stereoEyes = lastStereoEyes,
            stereoPreviewEnabled = stereoPreviewEnabled,
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            fovDegrees = fovDegrees,
        )
        if (cullingParams.bypassBackgroundPrepCache) return
        bgPrepWorker.scheduleIfStale(
            cullingParams = cullingParams,
            scene = session.scene,
            drawDistanceMeters = effectiveDrawDistanceMeters(),
            culler = frustumCuller,
            filter = resolveEffectiveGlesRenderFilter(renderDebugFilter, cinematicLook.isolateSelfOnly, selfLocalId),
            selfLocalId = selfLocalId,
            isMouselook = cameraRig.mode == CameraMode.MOUSELOOK,
            waterHiddenLocalIds = waterHiddenLocalIds,
            isAvatarJellyDolled = avatarTracker::isJellyDolled,
            derenderedIds = assetBlacklist.objectAndAvatarIds,
            selfAvatarId = session.selfId,
            blacklistVersion = blacklistVersion.get(),
            minScreenSizePx = WorldRenderOptimization.resolveScreenSizeCullMinPx(
                deviceTier = deviceTier,
                thermalTier = framePacing.appliedThermalTier,
                batterySaverEnabled = effectiveBatterySaver,
            ),
            exemptLocalIds = selectedLocalIds,
            priorVisibleLocalIds = lastVisibleCandidateIds,
            meshDecodeVersion = meshes.decodeCompletionVersion,
            isHeadRiggedMesh = meshes::peekIsHeadRigged,
            jellyDollStateVersion = avatarTracker.jellyDollStateVersion,
            crowdBudget = SharedCrowdBudgetPolicy.resolve(RenderTierPolicy.forTier(deviceTier), currentBudget),
            maxDrawnObjects = effectiveMaxDrawnObjects(),
            reflectionCuller = reflectionCulling.reflectionFrustumCuller,
            waterHeight = session.region.value?.waterHeight ?: lighting.waterHeight,
            localProbeVolume = reflectionCulling.localProbeCullingVolume,
            planarMirrorCuller = reflectionCulling.planarMirrorFrustumCuller,
            planarMirrorLocalId = reflectionCulling.activePlanarMirror?.localId,
        )
    }

    private fun syncSceneObjects(
        selfLocalId: Long?,
        nowNanos: Long,
    ) {
        val budget = currentBudget
        val filter = resolveEffectiveGlesRenderFilter(renderDebugFilter, cinematicLook.isolateSelfOnly, selfLocalId)
        val isMouselook = cameraRig.mode == CameraMode.MOUSELOOK
        lastSyncedMouselook = isMouselook
        val drawDist = effectiveDrawDistanceMeters()
        val culler = frustumCuller
        val sceneVersion = session.scene.structuralVersion
        val activeCubemapPose = activeFrameCubemapToken.pose
        val cullingPose = activeCubemapPose ?: if (stereoPreviewEnabled && viewportWidth >= 2) {
            lastStereoEyes?.first ?: lastCameraPose
        } else {
            lastCameraPose
        }
        val camForward = BackgroundFramePrepWorker.cameraForwardFromPose(cullingPose)
        val cullingParams = CubemapCaptureCoordinator.resolveCullingParams(
            cubemapOverride = activeCubemapPose,
            monoPose = lastCameraPose,
            monoCamPos = Vec3(camPos[0], camPos[1], camPos[2]),
            stereoEyes = lastStereoEyes,
            stereoPreviewEnabled = stereoPreviewEnabled,
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            fovDegrees = fovDegrees,
        )
        val camVec = cullingParams.camPos
        val keep = HashSet<Long>()
        val blacklist = assetBlacklist
        val blVer = blacklistVersion.get()
        val derenderedIds = blacklist.objectAndAvatarIds
        val selfUuid = session.selfId
        val minScreenSizePx = WorldRenderOptimization.resolveScreenSizeCullMinPx(
            deviceTier = deviceTier,
            thermalTier = framePacing.appliedThermalTier,
            batterySaverEnabled = effectiveBatterySaver,
        )
        val vpHeight = cullingParams.viewportHeightPx
        val currentFov = cullingParams.fovYDegrees
        val exemptIds = selectedLocalIds
        val meshDecodeVer = meshes.decodeCompletionVersion
        val maxObjects = effectiveMaxDrawnObjects()
        val crowdBudget = SharedCrowdBudgetPolicy.resolve(
            tierPolicy = RenderTierPolicy.forTier(deviceTier),
            budget = budget,
        )
        val jellyStateVer = avatarTracker.jellyDollStateVersion
        val reflCuller = reflectionCulling.reflectionFrustumCuller
        val reflWaterHeight = session.region.value?.waterHeight ?: lighting.waterHeight
        val localProbeVol = reflectionCulling.localProbeCullingVolume
        val mirrorCuller = reflectionCulling.planarMirrorFrustumCuller
        val mirrorLocalId = if (mirrorCuller != null) reflectionCulling.activePlanarMirror?.localId else null
        val culling =
            (
                if (cullingParams.bypassBackgroundPrepCache) {
                    null
                } else {
                    bgPrepWorker.consumeIfFresh(
                        sceneVersion = sceneVersion,
                        camPos = camVec,
                        drawDistanceMeters = drawDist,
                        isMouselook = isMouselook,
                        filter = filter,
                        selfLocalId = selfLocalId,
                        blacklistVersion = blVer,
                        camForward = camForward,
                        minScreenSizePx = minScreenSizePx,
                        viewportHeightPx = vpHeight,
                        fovYDegrees = currentFov,
                        exemptLocalIds = exemptIds,
                        meshDecodeVersion = meshDecodeVer,
                        jellyDollStateVersion = jellyStateVer,
                        cullWorldAnimeshByScreenSize = crowdBudget.cullWorldAnimeshByScreenSize,
                        maxDrawnObjects = maxObjects,
                        minWorldGeometryShare = crowdBudget.minWorldGeometryShare,
                        reflectionEnabled = reflCuller != null,
                        waterHeight = reflWaterHeight,
                        localProbeLocalId = localProbeVol?.probeLocalId,
                        planarMirrorLocalId = mirrorLocalId,
                    )
                }
                ) ?: SharedSceneCuller.collectCandidates(
                scene = session.scene,
                camX = camVec.x,
                camY = camVec.y,
                camZ = camVec.z,
                drawDistanceMeters = drawDist,
                culler = culler,
                filter = filter,
                selfLocalId = selfLocalId,
                isMouselook = isMouselook,
                waterHiddenLocalIds = waterHiddenLocalIds,
                isJellyDolled = avatarTracker::isJellyDolled,
                derenderedIds = derenderedIds,
                selfAvatarId = selfUuid,
                minScreenSizePx = minScreenSizePx,
                viewportHeightPx = vpHeight,
                fovYDegrees = currentFov,
                exemptLocalIds = exemptIds,
                priorVisibleLocalIds = lastVisibleCandidateIds,
                isHeadRiggedMesh = meshes::peekIsHeadRigged,
                cullWorldAnimeshByScreenSize = crowdBudget.cullWorldAnimeshByScreenSize,
                reflectionCuller = reflCuller,
                mouselookSelfVisibility = mouselookSelfVisibilitySnapshot,
                localProbeVolume = localProbeVol,
                planarMirrorCuller = mirrorCuller,
                scratch = sceneCullerScratch,
            )
        cubemapCapture.markSceneSynced(activeFrameCubemapToken)
        val candidates = culling.candidates
        lastVisibleCandidateIds.clear()
        for (c in candidates) {
            lastVisibleCandidateIds += c.obj.localId
        }
        val secondaryBudget = if (reflCuller != null || localProbeVol != null || mirrorCuller != null) {
            SharedSceneCuller.DEFAULT_MAX_SECONDARY_REFLECTION_OBJECTS
        } else {
            0
        }
        val budgetedCandidates = SharedSceneCuller.selectDrawBudgetCandidates(
            candidates = candidates,
            maxDrawnObjects = maxObjects,
            minWorldGeometryShare = crowdBudget.minWorldGeometryShare,
            maxSecondaryReflectionObjects = secondaryBudget,
        )
        reflectionCulling.recordReflectionOnlyCandidates(budgetedCandidates)
        val avatarsCount = culling.avatarsCount
        val attachmentsCount = culling.attachmentsCount
        val culled = culling.culledCount
        var meshesPending = 0
        var meshesFailed = 0
        var drawSetMutated = false

        var created = 0
        var gpuSkinnedCount = 0
        pendingRiggedAttachmentOwners.clear()
        val maxBonesSupported = shaders?.maxBonesForRiggedMesh() ?: GlesShaderCatalog.MAX_GPU_BONES_ES2
        lastAppliedMaxBonesSupported = maxBonesSupported
        val canGpuSkin = gpuSkinningEnabled && useEs3Pipeline && glContext.supportsHardwareSkinning
        val effectiveLodFactor = (lodFactor * budget.lodScaleMultiplier).coerceAtLeast(0.25f)

        val totalKeepLimit = maxObjects + secondaryBudget
        for (c in budgetedCandidates) {
            if (keep.size >= totalKeepLimit) break
            val o = c.obj
            val attachRoot = c.attachRoot
            val ownerAv = c.ownerAvatar
            val dist = sqrt(c.distSq)
            val rawRad = maxOf(abs(o.scale.x), abs(o.scale.y), abs(o.scale.z), 0.5f)
            val rad = if (ownerAv != null) maxOf(rawRad, AVATAR_ATTACHMENT_MIN_RADIUS) else rawRad
            val lod =
                if (!o.isAvatar && (o.pcode == PCode.PRIM || PCode.isFoliage(o.pcode))) {
                    MeshLod.selectLodName(dist, rad, effectiveLodFactor, currentLod = drawn[o.localId]?.meshLod)
                } else {
                    null
                }
            val sig = objectSignature(o, lod, ownerAv?.localId ?: 0L, maxBonesSupported, attachRoot?.attachmentPoint ?: 0)

            val existing = drawn[o.localId]
            val avatarStateForMorph = if (o.isAvatar) avatarTracker.stateFor(o.localId) else null
            val isSelfAvatarForMorph = o.isAvatar && o.localId == selfLocalId
            val wantsDedicatedMorphFaces = o.isAvatar && (
                isSelfAvatarForMorph ||
                    (avatarStateForMorph != null && avatarStateForMorph.vertexMorphEligible && !avatarStateForMorph.cachedBodyMorphWeights.isNeutral)
                )
            val needsAvatarMorphOwnershipUpgrade = o.isAvatar &&
                existing != null &&
                existing.isGpuSkinned &&
                !existing.hasOwnedFaces &&
                wantsDedicatedMorphFaces
            val needsAvatarMorphOwnershipDowngrade = o.isAvatar &&
                existing != null &&
                existing.isGpuSkinned &&
                existing.hasOwnedFaces &&
                !isSelfAvatarForMorph &&
                !wantsDedicatedMorphFaces
            val d =
                DrawnRetentionPolicy.resolveDrawn(
                    existing = existing,
                    signatureMatches = existing != null &&
                        existing.signature == sig &&
                        !needsAvatarMorphOwnershipUpgrade &&
                        !needsAvatarMorphOwnershipDowngrade,
                    created = created,
                    maxCreatePerSync = budget.maxCreatePerSync,
                    onCapDeferred = { forceSync = true },
                    buildReplacement = {
                        buildDrawnObject(
                            o,
                            sig,
                            lod,
                            ownerAv,
                            attachRoot,
                            selfLocalId,
                            canGpuSkin,
                            maxBonesSupported,
                        ).also { built ->
                            if (built == null) {
                                val s = o.sculpt
                                if (s?.kind == SculptKind.MESH) {
                                    if (meshes.failure(s.assetId) != null) {
                                        meshesFailed++
                                    } else {
                                        meshesPending++
                                        if (ownerAv != null) {
                                            pendingRiggedAttachmentOwners += ownerAv.localId
                                        }
                                    }
                                }
                            }
                        }
                    },
                    onReplace = { old, replacement ->
                        drawn[o.localId] = replacement
                        ownedDrawnGeometryTracker.onReplace(old, replacement)
                        if (old != null) {
                            touchDrawnTextures(old)
                            old.destroy()
                            dynamicDrawnIndex.remove(o.localId)
                        }
                        dynamicDrawnIndex.register(o, replacement)
                        readyAttachmentsVersion++
                        created++
                        drawSetMutated = true
                    },
                )
            if (d == null) {
                if (created >= budget.maxCreatePerSync) {
                    keep += o.localId
                }
                continue
            }

            keep += o.localId
            if (d.isGpuSkinned) gpuSkinnedCount++
            updateObjectTransform(d, o, c.pos, c.rot, ownerAv, attachRoot, nowNanos = nowNanos)
        }

        val toRemove = drawn.keys.filter { it !in keep }
        for (id in toRemove) {
            drawn.remove(id)?.let { removed ->
                ownedDrawnGeometryTracker.onRemove(removed)
                touchDrawnTextures(removed)
                removed.destroy()
            }
            dynamicDrawnIndex.remove(id)
            pendingTextureIndex.clearObject(id)
            avatarRevealCoordinator.remove(id)
            readyAttachmentsVersion++
            drawSetMutated = true
        }
        avatarRevealCoordinator.pruneAbsent(drawn.keys)
        if (drawSetMutated) {
            retainedDrawCache.invalidate()
            sunShadowSceneMotionDirty = true
            projectorShadowSceneMotionDirty = true
        }

        val currentMaterialVersion = materialFetcher?.completionVersion ?: 0L
        val materialVersionChanged = currentMaterialVersion != lastBomMaterialVersion
        if (
            GlesAvatarSyncCoordinator.syncJointOverridesAndBom(
                drawn = drawn,
                avatarTracker = avatarTracker,
                scene = session.scene,
                drawSetMutated = drawSetMutated,
                readyAttachmentsVersion = readyAttachmentsVersion,
                materialVersion = currentMaterialVersion,
                baseColorResolver = ::resolveBaseColorNoFetch,
                faceCountLookup = attachmentFaceCountLookup,
                materialVersionChanged = materialVersionChanged,
                pbrFaceVisibleResolver = ::isPbrFaceVisibleNoFetch,
                isRiggedLookup = attachmentIsRiggedLookup,
            )
        ) {
            retainedDrawCache.invalidate()
        }
        lastBomMaterialVersion = currentMaterialVersion

        if (budget.predictivePreloadsAllowed) {
            textures?.let { runPredictiveTexturePreload(it, nowNanos) }
        } else {
            predictivePreloadCoordinator.clearAll()
        }
        reclaimRetiredGeometry()

        if (drawSetMutated || nowNanos - lastA11ySyncNanos >= 1_000_000_000L) {
            lastA11ySyncNanos = nowNanos
            var a11yFp = (displayedHudId?.hashCode() ?: 0) * 31 + wornHuds.size
            for ((localId, d) in drawn.entries) {
                if (localId == selfLocalId || d.isBodyAttachment) continue
                val o = session.scene.get(localId) ?: continue
                val interactive =
                    o.isAvatar ||
                        (o.updateFlags and 0x00000084L) != 0L ||
                        !o.text.isNullOrBlank() ||
                        session.objectPropertiesFor(o.localId, o.fullId)?.name?.isNotBlank() == true
                if (!interactive) continue
                a11yFp = a11yFp * 31 + localId.hashCode()
                a11yFp = a11yFp * 31 + (d.worldCenterPos.x * 10f).toInt()
                a11yFp = a11yFp * 31 + (d.worldCenterPos.y * 10f).toInt()
                a11yFp = a11yFp * 31 + (d.worldCenterPos.z * 10f).toInt()
            }
            if (drawSetMutated || a11yFp != lastA11ySyncFingerprint) {
                lastA11ySyncFingerprint = a11yFp
                attachedSurface?.invalidateVirtualNodes()
            }
        }

        stats =
            stats.copy(
                objectsInRegion = session.scene.size,
                drawn = drawn.size,
                meshesPending = meshesPending,
                meshesFailed = meshesFailed,
                avatars = avatarsCount,
                attachments = attachmentsCount,
                culled = culled,
                jellyDolls = avatarTracker.jellyDollCount(),
                gpuSkinned = gpuSkinnedCount,
                lights = activeLights.size,
                waterPrims = waterPrimRenderer.activeCount,
                engineLabel = glContext.engineLabel,
            )
    }

    private val attachmentTriangleLookup: (SimObject) -> Int = { obj ->
        val sculpt = obj.sculpt
        if (sculpt != null && sculpt.kind == SculptKind.MESH) {
            meshes.peekTriangleCount(sculpt.assetId) ?: AvatarComplexity.defaultTriangleEstimate(obj)
        } else {
            AvatarComplexity.defaultTriangleEstimate(obj)
        }
    }

    private val attachmentFaceCountLookup: (SimObject) -> Int? = { obj ->
        drawn[obj.localId]?.faces?.size?.takeIf { it > 0 }
            ?: obj.sculpt?.takeIf { it.kind == SculptKind.MESH }?.let { meshes.peekFaceCount(it.assetId) }
    }

    private val attachmentIsRiggedLookup: (SimObject) -> Boolean = { obj ->
        drawn[obj.localId]?.isRiggedAttachment == true ||
            (obj.sculpt?.takeIf { it.kind == SculptKind.MESH }?.let { meshes.peekIsRigged(it.assetId) } == true)
    }

    private val attachmentNameLookup: (SimObject) -> String? = { obj ->
        session.objectPropertiesFor(obj.localId, obj.fullId)?.name
    }

    private fun resolveBaseColorNoFetch(o: SimObject, faceIndex: Int): UUID? {
        if (!pbrMaterialsEnabled) return null
        val matOverride = session.scene.overridesFor(o.localId)?.get(faceIndex)
        matOverride?.textures?.getOrNull(TextureSlot.BASE_COLOR.ordinal)?.let { return it }
        val matId = o.materialIds.getOrNull(faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID } ?: return null
        return materialFetcher?.peek(matId)?.textures?.get(TextureSlot.BASE_COLOR)
    }

    private fun isPbrFaceVisibleNoFetch(o: SimObject, faceIndex: Int): Boolean {
        if (!pbrMaterialsEnabled) return true
        val matOverride = session.scene.overridesFor(o.localId)?.get(faceIndex)
        val matId = o.materialIds.getOrNull(faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
        if (matOverride == null && matId == null) return true
        val base = matId?.let { materialFetcher?.peek(it) }
        return AvatarAppearanceResolver.isPbrFaceVisible(base, matOverride)
    }

    private fun buildDrawnObject(
        o: SimObject,
        sig: Int,
        lod: String?,
        ownerAv: SimObject?,
        attachRoot: SimObject?,
        selfLocalId: Long?,
        canGpuSkin: Boolean,
        maxBonesSupported: Int,
    ): GlesDrawnObject? {
        val isEs3 = useEs3Pipeline
        val supportsUintIndices = glContext.supportsUintIndices
        val attName = attachRoot?.let { AttachmentPoint.of(it.attachmentPoint)?.name }
        val isSelfAtt = attachRoot != null && ownerAv?.localId == selfLocalId

        if (o.isAvatar) {
            val avatarState = avatarTracker.stateFor(o.localId)
            val pose = avatarState?.pose ?: AvatarRig.computePose(o.scale.z)
            val skin = AvatarBodyMesh.SKIN
            val poseRev = avatarState?.poseRevision ?: -1L
            val isSelfAv = o.localId == selfLocalId
            val vertexMorphs = if (isSelfAv) {
                avatarState?.cachedBodyMorphWeights ?: ClassicVertexMorphWeights.NEUTRAL
            } else {
                avatarState?.effectiveVertexMorphs ?: ClassicVertexMorphWeights.NEUTRAL
            }
            val morphRev = avatarState?.vertexMorphRevision ?: 0L
            val needsDedicatedGpuBody = isSelfAv || !vertexMorphs.isNeutral
            val bindFaces = if (needsDedicatedGpuBody) {
                AvatarBodyMesh.bindFacesFor(vertexMorphs)
            } else {
                AvatarBodyMesh.FACES
            }
            when (val bodyPlan = planGlesAvatarBodySkinning(canGpuSkin, maxBonesSupported, faces = bindFaces)) {
                is GlesRiggedSkinningPlan.DirectGpu -> {
                    val cacheKey = GlesRiggedMeshCacheKey(
                        assetId = SharedGeometryKey.RiggedMesh.AVATAR_BODY_MESH_ASSET_ID,
                        lod = SharedGeometryKey.RiggedMesh.AVATAR_BODY_LOD,
                        maxBoneIndex = bodyPlan.boneCount - 1,
                        maxBonesLimit = maxBonesSupported,
                        isEs3 = isEs3,
                    )
                    val sharedNeutralBufs = riggedMeshCache.getOrPut(cacheKey) {
                        uploadRiggedShared(
                            assetId = SharedGeometryKey.RiggedMesh.AVATAR_BODY_MESH_ASSET_ID,
                            lod = SharedGeometryKey.RiggedMesh.AVATAR_BODY_LOD,
                            faces = AvatarBodyMesh.FACES,
                            maxBoneIndex = bodyPlan.boneCount - 1,
                            maxBonesLimit = maxBonesSupported,
                            isEs3 = isEs3,
                        )
                    } ?: emptyList()
                    val bufs: List<GlesMeshBuffer>
                    var ownedFacesMask: BooleanArray? = null
                    if (needsDedicatedGpuBody) {
                        val maxBoneIdx = (bodyPlan.boneCount - 1).coerceAtLeast(0)
                        val dedicatedMorphBufs = bodyPlan.faces
                            .filter { AvatarBodyMesh.isMorphableFaceIndex(it.faceIndex) }
                            .flatMap { f ->
                                GlesGeometryBuilder.uploadRiggedFaces(
                                    face = f,
                                    maxBoneIndex = maxBoneIdx,
                                    dynamicUsage = true,
                                    isEs3 = isEs3,
                                    scratchPool = sharedPool.geometryScratchPool,
                                    supportsUintIndices = supportsUintIndices,
                                )
                            }
                        val split = SplitAvatarBodyOwnership.assembleSplitBody(
                            sharedNeutralFaces = sharedNeutralBufs,
                            dedicatedMorphableFaces = dedicatedMorphBufs,
                            faceIndexOf = { it.faceIndex },
                        )
                        if (split != null) {
                            bufs = split.faces
                            ownedFacesMask = split.ownedFaces
                        } else {
                            for (b in dedicatedMorphBufs) b.destroy()
                            bufs = bodyPlan.faces.flatMap { f ->
                                GlesGeometryBuilder.uploadRiggedFaces(
                                    face = f,
                                    maxBoneIndex = maxBoneIdx,
                                    dynamicUsage = true,
                                    isEs3 = isEs3,
                                    scratchPool = sharedPool.geometryScratchPool,
                                    supportsUintIndices = supportsUintIndices,
                                )
                            }
                        }
                    } else {
                        bufs = sharedNeutralBufs
                    }
                    if (bufs.isNotEmpty()) {
                        val hasRiggedFace = bufs.any { it.isRigged }
                        val fallbackAvatarHalf = Vec3(0.35f, 0.35f, (o.scale.z * 0.5f).coerceIn(0.4f, 2.2f))
                        val initialAvatarHalf = computeGlesInitialPosedHalfExtents(
                            jointBounds = AvatarBodyMesh.JOINT_BOUNDS,
                            skin = skin,
                            pose = pose,
                            flattenBonePalette = { s, p ->
                                avatarTracker.flattenBonePalette(s, p, initialPaletteScratch).also { initialPaletteScratch = it }
                            },
                            boundsScratch = posedBoundsScratch,
                            fallback = fallbackAvatarHalf,
                        )
                        return GlesDrawnObject(
                            localId = o.localId,
                            signature = sig,
                            faces = bufs,
                            apps = bufs.map { o.textures?.face(it.faceIndex) },
                            ownsFaces = needsDedicatedGpuBody && ownedFacesMask == null,
                            ownedFaces = ownedFacesMask,
                            ownerAvatarLocalId = o.localId,
                            jointBounds = AvatarBodyMesh.JOINT_BOUNDS,
                            isGpuSkinned = hasRiggedFace,
                            boneCount = if (hasRiggedFace) bodyPlan.boneCount else 0,
                            isSelfAvatar = isSelfAv,
                            geometryKind = "AvatarBody",
                            localHalfExtents = initialAvatarHalf,
                        ).also { drawnObj ->
                            val _ = updateRiggedPose(drawnObj, skin, pose, bindFaces)
                            drawnObj.appliedPoseRevision = poseRev
                            drawnObj.appliedVertexMorphRevision = morphRev
                            drawnObj.appliedVertexMorphs = vertexMorphs
                        }
                    }
                }

                is GlesRiggedSkinningPlan.PerFaceCompacted -> {
                    if (bodyPlan.allFacesCompacted) {
                        val compactedFaces = bodyPlan.compactedFaces.map { it!! }
                        val maxCompactedIdx =
                            ((compactedFaces.maxOfOrNull { it.activeJointIndices.size } ?: 1) - 1)
                                .coerceAtLeast(
                                    0,
                                )
                        val cacheKey = GlesRiggedMeshCacheKey(
                            assetId = SharedGeometryKey.RiggedMesh.AVATAR_BODY_MESH_ASSET_ID,
                            lod = SharedGeometryKey.RiggedMesh.AVATAR_BODY_LOD,
                            maxBoneIndex = maxCompactedIdx,
                            maxBonesLimit = maxBonesSupported,
                            isEs3 = isEs3,
                        )
                        val cachedBufs = riggedMeshCache[cacheKey]
                        val cachedActiveJoints = riggedCompactedActiveJoints[cacheKey]
                        val sharedNeutralBufs: List<GlesMeshBuffer>
                        val sharedNeutralActiveJoints: List<IntArray?>
                        if (cachedBufs != null && cachedActiveJoints != null && cachedActiveJoints.size == cachedBufs.size) {
                            sharedNeutralBufs = cachedBufs
                            sharedNeutralActiveJoints = cachedActiveJoints
                        } else {
                            val neutralPlan = if (bindFaces === AvatarBodyMesh.FACES) {
                                compactedFaces
                            } else {
                                val neutralCompactedPlan = planGlesAvatarBodySkinning(
                                    canGpuSkin = canGpuSkin,
                                    maxBonesSupported = maxBonesSupported,
                                    faces = AvatarBodyMesh.FACES,
                                ) as? GlesRiggedSkinningPlan.PerFaceCompacted
                                neutralCompactedPlan?.compactedFaces?.mapNotNull { it } ?: compactedFaces
                            }
                            sharedNeutralBufs =
                                uploadRiggedShared(
                                    assetId = SharedGeometryKey.RiggedMesh.AVATAR_BODY_MESH_ASSET_ID,
                                    lod = SharedGeometryKey.RiggedMesh.AVATAR_BODY_LOD,
                                    faces = neutralPlan.map { it.face },
                                    maxBoneIndex = maxCompactedIdx,
                                    maxBonesLimit = maxBonesSupported,
                                    isEs3 = isEs3,
                                )
                            sharedNeutralActiveJoints =
                                sharedNeutralBufs.map { b ->
                                    neutralPlan
                                        .firstOrNull { it.face.faceIndex == b.faceIndex }
                                        ?.activeJointIndices
                                }
                            if (sharedNeutralBufs.isNotEmpty()) {
                                riggedMeshCache[cacheKey] = sharedNeutralBufs
                                riggedCompactedActiveJoints[cacheKey] = sharedNeutralActiveJoints
                            }
                        }
                        val bufs: List<GlesMeshBuffer>
                        val activeJoints: List<IntArray?>
                        var ownedFacesMask: BooleanArray? = null
                        if (needsDedicatedGpuBody) {
                            val dedicatedMorphBufs = compactedFaces
                                .filter { AvatarBodyMesh.isMorphableFaceIndex(it.face.faceIndex) }
                                .flatMap { cf ->
                                    GlesGeometryBuilder.uploadRiggedFaces(
                                        face = cf.face,
                                        maxBoneIndex = maxCompactedIdx,
                                        dynamicUsage = true,
                                        isEs3 = isEs3,
                                        scratchPool = sharedPool.geometryScratchPool,
                                        supportsUintIndices = supportsUintIndices,
                                    )
                                }
                            val split = SplitAvatarBodyOwnership.assembleSplitBody(
                                sharedNeutralFaces = sharedNeutralBufs,
                                dedicatedMorphableFaces = dedicatedMorphBufs,
                                faceIndexOf = { it.faceIndex },
                            )
                            if (split != null && split.faces.size == sharedNeutralActiveJoints.size) {
                                bufs = split.faces
                                ownedFacesMask = split.ownedFaces
                                activeJoints = List(bufs.size) { idx ->
                                    if (split.ownedFaces[idx]) {
                                        compactedFaces
                                            .firstOrNull { it.face.faceIndex == bufs[idx].faceIndex }
                                            ?.activeJointIndices
                                            ?: sharedNeutralActiveJoints[idx]
                                    } else {
                                        sharedNeutralActiveJoints[idx]
                                    }
                                }
                            } else {
                                for (b in dedicatedMorphBufs) b.destroy()
                                bufs = compactedFaces.flatMap { cf ->
                                    GlesGeometryBuilder.uploadRiggedFaces(
                                        face = cf.face,
                                        maxBoneIndex = maxCompactedIdx,
                                        dynamicUsage = true,
                                        isEs3 = isEs3,
                                        scratchPool = sharedPool.geometryScratchPool,
                                        supportsUintIndices = supportsUintIndices,
                                    )
                                }
                                activeJoints = bufs.map { b ->
                                    compactedFaces
                                        .firstOrNull { it.face.faceIndex == b.faceIndex }
                                        ?.activeJointIndices
                                }
                            }
                        } else {
                            bufs = sharedNeutralBufs
                            activeJoints = sharedNeutralActiveJoints
                        }
                        if (bufs.isNotEmpty()) {
                            val boneCounts = IntArray(bufs.size) { idx -> activeJoints[idx]?.size ?: 0 }
                            val fallbackAvatarHalf = Vec3(0.35f, 0.35f, (o.scale.z * 0.5f).coerceIn(0.4f, 2.2f))
                            val initialAvatarHalf = computeGlesInitialPosedHalfExtents(
                                jointBounds = AvatarBodyMesh.JOINT_BOUNDS,
                                skin = skin,
                                pose = pose,
                                flattenBonePalette = { s, p ->
                                    avatarTracker.flattenBonePalette(s, p, initialPaletteScratch).also { initialPaletteScratch = it }
                                },
                                boundsScratch = posedBoundsScratch,
                                fallback = fallbackAvatarHalf,
                            )
                            return GlesDrawnObject(
                                localId = o.localId,
                                signature = sig,
                                faces = bufs,
                                apps = bufs.map { o.textures?.face(it.faceIndex) },
                                ownsFaces = needsDedicatedGpuBody && ownedFacesMask == null,
                                ownedFaces = ownedFacesMask,
                                ownerAvatarLocalId = o.localId,
                                jointBounds = AvatarBodyMesh.JOINT_BOUNDS,
                                isGpuSkinned = bufs.any { it.isRigged },
                                boneCount = boneCounts.maxOrNull() ?: 0,
                                faceActiveJoints = activeJoints,
                                faceBoneCounts = boneCounts,
                                isSelfAvatar = isSelfAv,
                                geometryKind = "AvatarBody",
                                localHalfExtents = initialAvatarHalf,
                            ).also { drawnObj ->
                                val _ = updateRiggedPose(drawnObj, skin, pose, bindFaces)
                                drawnObj.appliedPoseRevision = poseRev
                                drawnObj.appliedVertexMorphRevision = morphRev
                                drawnObj.appliedVertexMorphs = vertexMorphs
                            }
                        }
                    }
                }

                is GlesRiggedSkinningPlan.MeshCompacted,
                GlesRiggedSkinningPlan.CpuOnly,
                -> Unit
            }
            val bufs =
                AvatarBodyMesh.skinFor(pose, vertexMorphs).flatMap {
                    GlesGeometryBuilder.uploadStaticFaces(
                        it,
                        dynamicUsage = true,
                        isEs3 = isEs3,
                        supportsUintIndices = supportsUintIndices,
                    )
                }
            if (bufs.isEmpty()) return null
            val fallbackAvatarHalf = Vec3(0.35f, 0.35f, (o.scale.z * 0.5f).coerceIn(0.4f, 2.2f))
            var initialPosedCenter: Vec3? = null
            val initialAvatarHalf = computeGlesInitialPosedHalfExtents(
                jointBounds = AvatarBodyMesh.COMPACTED_JOINT_BOUNDS,
                skin = AvatarBodyMesh.SKIN,
                pose = pose,
                flattenBonePalette = { s, p ->
                    avatarTracker.flattenCompactedBonePalette(
                        s,
                        p,
                        AvatarBodyMesh.COMPACTED_MESH.activeJointIndices,
                        initialPaletteScratch,
                    ).also { initialPaletteScratch = it }
                },
                boundsScratch = posedBoundsScratch,
                fallback = fallbackAvatarHalf,
                onPosedBoundsEvaluated = { cx, cy, cz, _, _, _ ->
                    if (cx.isFinite() && cy.isFinite() && cz.isFinite()) {
                        initialPosedCenter = Vec3(cx, cy, cz)
                    }
                },
            )
            return GlesDrawnObject(
                localId = o.localId,
                signature = sig,
                faces = bufs,
                apps = bufs.map { o.textures?.face(it.faceIndex) },
                ownsFaces = true,
                ownerAvatarLocalId = o.localId,
                jointBounds = AvatarBodyMesh.COMPACTED_JOINT_BOUNDS,
                isSelfAvatar = isSelfAv,
                geometryKind = "AvatarBody",
                localHalfExtents = initialAvatarHalf,
            ).also {
                initialPosedCenter?.let { c ->
                    it.localPosedCenter[0] = c.x
                    it.localPosedCenter[1] = c.y
                    it.localPosedCenter[2] = c.z
                    it.hasLocalPosedCenter = true
                }
                it.appliedPoseRevision = poseRev
                it.appliedVertexMorphRevision = morphRev
                it.appliedVertexMorphs = vertexMorphs
            }
        }

        val s = o.sculpt
        if (s != null && s.kind == SculptKind.MESH) {
            val chosenLod = lod ?: "high_lod"
            val mask = Geometry.mirrorMask(o.scale.x, o.scale.y, o.scale.z)
            val animeshRoot = session.scene.animeshRoot(o)
            val isAnimesh = animeshRoot != null
            val animeshRootId = animeshRoot?.localId
            // Pure static world meshes (non-attachment, non-Animesh) can upload straight from
            // local/shared pool without touching MeshFetcher or disk cache.
            if (ownerAv == null && !isAnimesh) {
                val planarKey = PlanarUvProjector.cacheKey(o.textures, o.scale)
                val bufs =
                    uploadCachedMesh(s.assetId, chosenLod, mask, planarKey, isEs3) {
                        meshes.request(s.assetId, preferredLod = chosenLod, highPriority = false)
                        meshes.peekNonBlocking(s.assetId, chosenLod)?.faces?.let { raw ->
                            val mirrored = if (mask != 0) raw.map { Geometry.mirrorFace(it, mask) } else raw
                            PlanarUvProjector.applyIfNeeded(mirrored, o.scale, o.textures)
                        }
                    } ?: return null
                if (bufs.isEmpty()) return null
                return GlesDrawnObject(
                    localId = o.localId,
                    signature = sig,
                    faces = bufs,
                    apps = bufs.map { o.textures?.face(it.faceIndex) },
                    ownsFaces = false,
                    ownerAvatarLocalId = null,
                    isBodyAttachment = attachRoot != null,
                    isSelfAttachment = isSelfAtt,
                    attachmentPointName = attName,
                    meshAssetId = s.assetId.toString(),
                    meshLod = chosenLod,
                    geometryKind = "LLMesh",
                )
            }
            val highPrio = auroraSettings.progressiveAvatarStreaming && ownerAv != null
            meshes.request(s.assetId, preferredLod = chosenLod, highPriority = highPrio)
            val decoded = meshes.peekNonBlocking(s.assetId, chosenLod) ?: return null
            val skin = decoded.skin
            if (skin != null && decoded.faces.any { it.isRigged }) {
                val boneCount = skin.jointNames.size
                val skinningPlan =
                    planGlesRiggedMeshSkinning(
                        faces = decoded.faces,
                        skinJointCount = boneCount,
                        canGpuSkin = canGpuSkin,
                        maxBonesSupported = maxBonesSupported,
                    )
                val initialPose =
                    if (isAnimesh) {
                        avatarTracker.animeshPoseFor(animeshRootId!!)
                            ?: AvatarRig.computeAnimeshPose()
                    } else {
                        avatarTracker.poseFor(ownerAv!!.localId) ?: AvatarRig.computePose(ownerAv.scale.z)
                    }
                val initialPoseRev =
                    if (isAnimesh) {
                        avatarTracker.animeshPoseRevision(animeshRootId!!)
                    } else {
                        avatarTracker.stateFor(ownerAv!!.localId)?.poseRevision ?: -1L
                    }

                val bufs: List<GlesMeshBuffer>
                var meshActiveJoints: IntArray? = null
                var faceActiveJoints: List<IntArray?>? = null
                var faceBoneCounts: IntArray? = null
                var cpuSkinningFaces: List<MeshFace?>? = null
                var effectiveBoneCount = 0
                var ownsFaces = true

                when (skinningPlan) {
                    is GlesRiggedSkinningPlan.DirectGpu -> {
                        val cacheKey = GlesRiggedMeshCacheKey(
                            assetId = s.assetId,
                            lod = chosenLod,
                            maxBoneIndex = skinningPlan.boneCount - 1,
                            maxBonesLimit = maxBonesSupported,
                            isEs3 = isEs3,
                        )
                        bufs = riggedMeshCache.getOrPut(cacheKey) {
                            uploadRiggedShared(
                                s.assetId,
                                chosenLod,
                                skinningPlan.faces,
                                skinningPlan.boneCount - 1,
                                maxBonesSupported,
                                isEs3,
                            )
                        } ?: emptyList()
                        effectiveBoneCount = skinningPlan.boneCount
                        ownsFaces = false
                    }

                    is GlesRiggedSkinningPlan.MeshCompacted -> {
                        val compactedMesh = skinningPlan.compacted
                        val maxCompactedIdx = (compactedMesh.boneCount - 1).coerceAtLeast(0)
                        val cacheKey = GlesRiggedMeshCacheKey(
                            assetId = s.assetId,
                            lod = chosenLod,
                            maxBoneIndex = maxCompactedIdx,
                            maxBonesLimit = maxBonesSupported,
                            isEs3 = isEs3,
                            meshLevelCompacted = true,
                        )
                        val cachedBufs = riggedMeshCache[cacheKey]
                        val cachedMeshJoints = riggedMeshCompactedActiveJoints[cacheKey]
                        val activeJoints: IntArray
                        if (cachedBufs != null && cachedMeshJoints != null) {
                            bufs = cachedBufs
                            activeJoints = cachedMeshJoints
                        } else {
                            bufs =
                                uploadRiggedShared(
                                    assetId = s.assetId,
                                    lod = chosenLod,
                                    faces = compactedMesh.faces,
                                    maxBoneIndex = maxCompactedIdx,
                                    maxBonesLimit = maxBonesSupported,
                                    isEs3 = isEs3,
                                )
                            activeJoints = compactedMesh.activeJointIndices
                            if (bufs.isNotEmpty()) {
                                riggedMeshCache[cacheKey] = bufs
                                riggedMeshCompactedActiveJoints[cacheKey] = activeJoints
                            }
                        }
                        meshActiveJoints = activeJoints
                        effectiveBoneCount = activeJoints.size
                        ownsFaces = false
                    }

                    is GlesRiggedSkinningPlan.PerFaceCompacted -> {
                        val compacted = skinningPlan.compactedFaces
                        if (skinningPlan.allFacesCompacted) {
                            val compactedFaces = compacted.map { it!! }
                            val maxCompactedIdx =
                                ((compactedFaces.maxOfOrNull { it.activeJointIndices.size } ?: 1) - 1)
                                    .coerceAtLeast(
                                        0,
                                    )
                            val cacheKey = GlesRiggedMeshCacheKey(
                                assetId = s.assetId,
                                lod = chosenLod,
                                maxBoneIndex = maxCompactedIdx,
                                maxBonesLimit = maxBonesSupported,
                                isEs3 = isEs3,
                            )
                            val cachedBufs = riggedMeshCache[cacheKey]
                            val cachedActiveJoints = riggedCompactedActiveJoints[cacheKey]
                            val activeList: List<IntArray?>
                            if (cachedBufs != null && cachedActiveJoints != null && cachedActiveJoints.size == cachedBufs.size) {
                                bufs = cachedBufs
                                activeList = cachedActiveJoints
                            } else {
                                bufs =
                                    uploadRiggedShared(
                                        assetId = s.assetId,
                                        lod = chosenLod,
                                        faces = compactedFaces.map { it.face },
                                        maxBoneIndex = maxCompactedIdx,
                                        maxBonesLimit = maxBonesSupported,
                                        isEs3 = isEs3,
                                    )
                                activeList =
                                    bufs.map { b ->
                                        compactedFaces
                                            .firstOrNull { it.face.faceIndex == b.faceIndex }
                                            ?.activeJointIndices
                                    }
                                if (bufs.isNotEmpty()) {
                                    riggedMeshCache[cacheKey] = bufs
                                    riggedCompactedActiveJoints[cacheKey] = activeList
                                }
                            }
                            faceActiveJoints = activeList
                            faceBoneCounts = IntArray(bufs.size) { idx -> activeList[idx]?.size ?: 0 }
                            effectiveBoneCount = faceBoneCounts.maxOrNull() ?: 0
                            ownsFaces = false
                        } else {
                            val pal = MeshSkinner.palette(skin, initialPose)
                            val builtBufs = ArrayList<GlesMeshBuffer>(decoded.faces.size)
                            val activeList = ArrayList<IntArray?>(decoded.faces.size)
                            val cpuFaces = ArrayList<MeshFace?>(decoded.faces.size)
                            for (idx in decoded.faces.indices) {
                                val comp = compacted[idx]
                                if (comp != null) {
                                    val uploaded =
                                        GlesGeometryBuilder.uploadRiggedFaces(
                                            comp.face,
                                            (comp.activeJointIndices.size - 1).coerceAtLeast(0),
                                            isEs3 = isEs3,
                                            supportsUintIndices = supportsUintIndices,
                                        )
                                    for (buf in uploaded) {
                                        builtBufs += buf
                                        activeList += comp.activeJointIndices
                                        cpuFaces += null
                                    }
                                } else {
                                    for (subFace in GlesGeometryBuilder.prepareFacesForUpload(decoded.faces[idx], supportsUintIndices)) {
                                        val uploaded =
                                            GlesGeometryBuilder.uploadStatic(
                                                MeshSkinner.skinFace(subFace, skin, initialPose, pal),
                                                dynamicUsage = true,
                                                isEs3 = isEs3,
                                                supportsUintIndices = supportsUintIndices,
                                            )
                                        if (uploaded != null) {
                                            builtBufs += uploaded
                                            activeList += null
                                            cpuFaces += subFace
                                        }
                                    }
                                }
                            }
                            bufs = builtBufs
                            faceActiveJoints = activeList
                            faceBoneCounts = IntArray(builtBufs.size) { idx -> activeList[idx]?.size ?: 0 }
                            cpuSkinningFaces = selectGlesCpuSkinningFaces(cpuFaces)
                            effectiveBoneCount = faceBoneCounts.maxOrNull() ?: 0
                        }
                    }

                    GlesRiggedSkinningPlan.CpuOnly -> {
                        val pal = MeshSkinner.palette(skin, initialPose)
                        val builtBufs = ArrayList<GlesMeshBuffer>(decoded.faces.size)
                        val cpuFaces = ArrayList<MeshFace?>(decoded.faces.size)
                        for (rawFace in decoded.faces) {
                            for (face in GlesGeometryBuilder.prepareFacesForUpload(rawFace, supportsUintIndices)) {
                                val uploaded =
                                    GlesGeometryBuilder.uploadStatic(
                                        MeshSkinner.skinFace(face, skin, initialPose, pal),
                                        dynamicUsage = true,
                                        isEs3 = isEs3,
                                        supportsUintIndices = supportsUintIndices,
                                    )
                                if (uploaded != null) {
                                    builtBufs += uploaded
                                    cpuFaces += face
                                }
                            }
                        }
                        bufs = builtBufs
                        cpuSkinningFaces = selectGlesCpuSkinningFaces(cpuFaces)
                    }
                }
                if (bufs.isEmpty()) return null
                val hasGpuSkinnedFace = bufs.any { it.isRigged }
                val jointBounds = decoded.jointBounds
                var initialPosedCullRadius = 0f
                var initialPosedCenter: Vec3? = null
                val initialHalfExtents = computeGlesInitialPosedHalfExtents(
                    jointBounds = jointBounds,
                    skin = skin,
                    pose = initialPose,
                    flattenBonePalette = { sk, p ->
                        avatarTracker.flattenBonePalette(sk, p, initialPaletteScratch).also { initialPaletteScratch = it }
                    },
                    boundsScratch = posedBoundsScratch,
                    onPosedBoundsEvaluated = { cx, cy, cz, hx, hy, hz ->
                        if (cx.isFinite() && cy.isFinite() && cz.isFinite()) {
                            initialPosedCenter = Vec3(cx, cy, cz)
                        }
                        if (isAnimesh) {
                            initialPosedCullRadius = SharedAvatarPoseCoordinator.conservativeBoundingSphereRadius(
                                cx,
                                cy,
                                cz,
                                hx,
                                hy,
                                hz,
                            )
                        }
                    },
                )
                return GlesDrawnObject(
                    localId = o.localId,
                    signature = sig,
                    faces = bufs,
                    apps = bufs.map { o.textures?.face(it.faceIndex) },
                    ownsFaces = ownsFaces,
                    isRiggedAttachment = ownerAv != null && !isAnimesh,
                    isAnimesh = isAnimesh,
                    animeshRootLocalId = animeshRootId,
                    ownerAvatarLocalId = ownerAv?.localId,
                    riggedSkin = skin,
                    jointBounds = jointBounds,
                    cpuSkinningFaces = cpuSkinningFaces,
                    isGpuSkinned = hasGpuSkinnedFace,
                    boneCount = if (hasGpuSkinnedFace) effectiveBoneCount else 0,
                    meshActiveJoints = meshActiveJoints,
                    faceActiveJoints = faceActiveJoints,
                    faceBoneCounts = faceBoneCounts,
                    isBodyAttachment = attachRoot != null,
                    isSelfAttachment = isSelfAtt,
                    attachmentPointName = attName,
                    meshAssetId = s.assetId.toString(),
                    meshLod = chosenLod,
                    geometryKind = "LLMesh",
                    localHalfExtents = initialHalfExtents,
                ).also { drawnObj ->
                    drawnObj.posedCullRadius = initialPosedCullRadius
                    initialPosedCenter?.let { c ->
                        drawnObj.localPosedCenter[0] = c.x
                        drawnObj.localPosedCenter[1] = c.y
                        drawnObj.localPosedCenter[2] = c.z
                        drawnObj.hasLocalPosedCenter = true
                    }
                    if (hasGpuSkinnedFace) {
                        val _ = updateRiggedPose(drawnObj, skin, initialPose, null)
                    }
                    drawnObj.appliedPoseRevision = initialPoseRev
                }
            }
            val planarKey = PlanarUvProjector.cacheKey(o.textures, o.scale)
            val bufs =
                uploadCachedMesh(s.assetId, chosenLod, mask, planarKey, isEs3) {
                    val mirrored = if (mask != 0) decoded.faces.map { Geometry.mirrorFace(it, mask) } else decoded.faces
                    PlanarUvProjector.applyIfNeeded(mirrored, o.scale, o.textures)
                } ?: return null
            if (bufs.isEmpty()) return null
            return GlesDrawnObject(
                localId = o.localId,
                signature = sig,
                faces = bufs,
                apps = bufs.map { o.textures?.face(it.faceIndex) },
                ownsFaces = false,
                ownerAvatarLocalId = ownerAv?.localId,
                isBodyAttachment = attachRoot != null,
                isSelfAttachment = isSelfAtt,
                attachmentPointName = attName,
                meshAssetId = s.assetId.toString(),
                meshLod = chosenLod,
                geometryKind = "LLMesh",
            )
        }

        if (s != null && s.kind == SculptKind.SCULPT) {
            val mask = Geometry.mirrorMask(o.scale.x, o.scale.y, o.scale.z)
            val gridSize = MeshLod.sculptGridForLodName(lod)
            val planarKey = PlanarUvProjector.cacheKey(o.textures, o.scale)
            val key = SharedGeometryKey.Sculpt(s.assetId, s.type, mask, gridSize, planarKey)
            val bufs =
                sculptCache[key] ?: uploadFromSharedOrBuild(key, isEs3) {
                    if (!sculpts.request(s.assetId)) return@uploadFromSharedOrBuild null
                    val img = sculpts.peek(s.assetId) ?: return@uploadFromSharedOrBuild null
                    val built = Sculpt.build(img, s.type, maxGrid = gridSize)
                    val mirrored = listOf(if (mask != 0) Geometry.mirrorFace(built, mask) else built)
                    PlanarUvProjector.applyIfNeeded(mirrored, o.scale, o.textures)
                }?.also { sculptCache[key] = it } ?: return null
            if (bufs.isEmpty()) return null
            return GlesDrawnObject(
                localId = o.localId,
                signature = sig,
                faces = bufs,
                apps = bufs.map { o.textures?.face(it.faceIndex) },
                ownsFaces = false,
                ownerAvatarLocalId = ownerAv?.localId,
                isBodyAttachment = attachRoot != null,
                isSelfAttachment = isSelfAtt,
                attachmentPointName = attName,
                meshAssetId = s.assetId.toString(),
                meshLod = lod,
                geometryKind = "Sculpt",
            )
        }

        if (PCode.isFoliage(o.pcode)) {
            val mask = Geometry.mirrorMask(o.scale.x, o.scale.y, o.scale.z)
            val detailTier = MeshLod.detailFromName(lod) ?: 3
            val species = FoliageMeshGenerator.normalizedSpeciesId(o.pcode, o.treeSpecies)
            val terrainKey = FoliageMeshGenerator.terrainConformanceKey(o, session.heightmap)
            val sharedKey = SharedGeometryKey.Foliage(o.pcode, species, detailTier, mask, terrainKey)
            val bufs =
                foliageCache[sharedKey] ?: uploadFromSharedOrBuild(sharedKey, isEs3) {
                    val raw = FoliageMeshGenerator.build(o, detailTier = detailTier, heightmap = session.heightmap)
                    if (raw.isEmpty()) {
                        null
                    } else if (mask != 0) {
                        raw.map { Geometry.mirrorFace(it, mask) }
                    } else {
                        raw
                    }
                }?.also { foliageCache[sharedKey] = it } ?: return null
            if (bufs.isEmpty()) return null
            return GlesDrawnObject(
                localId = o.localId,
                signature = sig,
                faces = bufs,
                apps = bufs.map { FoliageMeshGenerator.defaultFaceAppearance(o, it.faceIndex) },
                ownsFaces = false,
                ownerAvatarLocalId = ownerAv?.localId,
                isBodyAttachment = attachRoot != null,
                isSelfAttachment = isSelfAtt,
                attachmentPointName = attName,
                meshLod = lod,
                geometryKind = if (o.isTree) "Tree" else "Grass",
            )
        }

        if (o.pcode != PCode.PRIM) return null
        val mask = Geometry.mirrorMask(o.scale.x, o.scale.y, o.scale.z)
        val detail = MeshLod.primDetailForLodName(lod)
        val planarKey = PlanarUvProjector.cacheKey(o.textures, o.scale)
        if (o.flexible != null) {
            val flexKey = SharedGeometryKey.Prim(o.params, mask, detail, planarKey)
            val baseFaces =
                sharedPool.getOrPutFaces(flexKey) {
                    PlanarUvProjector.applyIfNeeded(
                        PrimVolume.build(o.params, detail = detail).faces.map { if (mask != 0) Geometry.mirrorFace(it, mask) else it },
                        o.scale,
                        o.textures,
                    )
                } ?: return null
            val preparedFlexFaces = baseFaces.flatMap { GlesGeometryBuilder.prepareFacesForUpload(it, supportsUintIndices) }
            val bufs =
                preparedFlexFaces.mapNotNull {
                    GlesGeometryBuilder.uploadStatic(
                        it,
                        dynamicUsage = true,
                        isEs3 = isEs3,
                        scratchPool = sharedPool.geometryScratchPool,
                        supportsUintIndices = supportsUintIndices,
                    )
                }
            sharedPool.consumeGeometryAfterGpuUpload(flexKey, keepCpuFacesForSkinning = false)
            if (bufs.isEmpty()) return null
            return GlesDrawnObject(
                localId = o.localId,
                signature = sig,
                faces = bufs,
                apps = bufs.map { o.textures?.face(it.faceIndex) },
                ownsFaces = true,
                baseFlexMesh = preparedFlexFaces,
                ownerAvatarLocalId = ownerAv?.localId,
                isBodyAttachment = attachRoot != null,
                isSelfAttachment = isSelfAtt,
                attachmentPointName = attName,
                meshLod = lod,
                geometryKind = "Prim",
            )
        }

        val cacheKey = PrimCacheKey(o.params, mask, detail, planarKey)
        val bufs =
            primCache[cacheKey] ?: uploadFromSharedOrBuild(SharedGeometryKey.Prim(o.params, mask, detail, planarKey), isEs3) {
                PlanarUvProjector.applyIfNeeded(
                    PrimVolume.build(o.params, detail = detail).faces.map { if (mask != 0) Geometry.mirrorFace(it, mask) else it },
                    o.scale,
                    o.textures,
                )
            }?.also { primCache[cacheKey] = it } ?: return null
        if (bufs.isEmpty()) return null
        return GlesDrawnObject(
            localId = o.localId,
            signature = sig,
            faces = bufs,
            apps = bufs.map { o.textures?.face(it.faceIndex) },
            ownsFaces = false,
            ownerAvatarLocalId = ownerAv?.localId,
            isBodyAttachment = attachRoot != null,
            isSelfAttachment = isSelfAtt,
            attachmentPointName = attName,
            meshLod = lod,
            geometryKind = "Prim",
        )
    }

    private fun uploadFromSharedOrBuild(
        sharedKey: SharedGeometryKey,
        isEs3: Boolean,
        supportsUintIndices: Boolean = glContext.supportsUintIndices,
        cpuFacesProvider: () -> List<MeshFace>?,
    ): List<GlesMeshBuffer>? {
        val entry = sharedPool.getGeometry(sharedKey)
        if (entry != null) {
            val existingPacked = entry.currentGlesPacked()
            if (existingPacked != null &&
                existingPacked.all {
                    (it.vertexCount <= GlesGeometryBuilder.MAX_USHORT_VERTICES && !it.useUintIndices) ||
                        (it.useUintIndices && supportsUintIndices)
                }
            ) {
                sharedPool.recordPackedHit()
                val uploaded =
                    existingPacked.mapNotNull {
                        GlesGeometryBuilder.uploadPacked(
                            it,
                            dynamicUsage = false,
                            isEs3 = isEs3,
                        )
                    }
                sharedPool.consumeGeometryAfterGpuUpload(sharedKey, keepCpuFacesForSkinning = false)
                return uploaded
            }
            if (sharedPool.isBackendSwapPinned) {
                val packed =
                    entry.faces.flatMap {
                        GlesGeometryBuilder.packStaticFaces(it, isEs3 = isEs3, supportsUintIndices = supportsUintIndices)
                    }
                sharedPool.attachGlesPacked(sharedKey, entry.faces, packed)
                return packed.mapNotNull { GlesGeometryBuilder.uploadPacked(it, dynamicUsage = false, isEs3 = isEs3) }
            }
            val uploaded =
                entry.faces.flatMap {
                    GlesGeometryBuilder.uploadStaticFaces(
                        it,
                        dynamicUsage = false,
                        isEs3 = isEs3,
                        scratchPool = sharedPool.geometryScratchPool,
                        supportsUintIndices = supportsUintIndices,
                    )
                }
            sharedPool.consumeGeometryAfterGpuUpload(sharedKey, keepCpuFacesForSkinning = false)
            return uploaded
        }
        val faces = cpuFacesProvider() ?: return null
        if (sharedPool.isBackendSwapPinned) {
            val packed =
                faces.flatMap {
                    GlesGeometryBuilder.packStaticFaces(it, isEs3 = isEs3, supportsUintIndices = supportsUintIndices)
                }
            sharedPool.putGeometry(sharedKey, faces, glesPacked = packed)
            return packed.mapNotNull { GlesGeometryBuilder.uploadPacked(it, dynamicUsage = false, isEs3 = isEs3) }
        }
        return faces.flatMap {
            GlesGeometryBuilder.uploadStaticFaces(
                it,
                dynamicUsage = false,
                isEs3 = isEs3,
                scratchPool = sharedPool.geometryScratchPool,
                supportsUintIndices = supportsUintIndices,
            )
        }
    }

    private fun uploadCachedMesh(
        assetId: UUID,
        lod: String,
        mask: Int,
        planarKey: PlanarUvCacheKey?,
        isEs3: Boolean,
        cpuFacesProvider: () -> List<MeshFace>?,
    ): List<GlesMeshBuffer>? {
        val key = MeshCacheKey(assetId, lod, mask, planarKey)
        meshCache[key]?.let { return it }
        val uploaded =
            uploadFromSharedOrBuild(
                SharedGeometryKey.Mesh(assetId, lod, mask, planarKey),
                isEs3,
                glContext.supportsUintIndices,
                cpuFacesProvider,
            )
                ?: return null
        meshCache[key] = uploaded
        return uploaded
    }

    private fun uploadRiggedShared(
        assetId: UUID,
        lod: String,
        faces: List<MeshFace>,
        maxBoneIndex: Int,
        maxBonesLimit: Int,
        isEs3: Boolean,
        supportsUintIndices: Boolean = glContext.supportsUintIndices,
    ): List<GlesMeshBuffer> {
        val key = SharedGeometryKey.RiggedMesh(assetId, lod, maxBoneIndex, maxBonesLimit)
        val entry = sharedPool.getGeometry(key)
        val existingPacked = entry?.currentGlesPacked()
        if (existingPacked != null &&
            existingPacked.all {
                (it.vertexCount <= GlesGeometryBuilder.MAX_USHORT_VERTICES && !it.useUintIndices) ||
                    (it.useUintIndices && supportsUintIndices)
            }
        ) {
            sharedPool.recordPackedHit()
            val uploaded =
                existingPacked.mapNotNull {
                    GlesGeometryBuilder.uploadPacked(
                        it,
                        dynamicUsage = false,
                        isEs3 = isEs3,
                    )
                }
            sharedPool.consumeGeometryAfterGpuUpload(key, keepCpuFacesForSkinning = false)
            return uploaded
        }
        if (sharedPool.isBackendSwapPinned) {
            val packed =
                faces.flatMap {
                    GlesGeometryBuilder.packRiggedFaces(
                        it,
                        maxBoneIndex,
                        isEs3 = isEs3,
                        supportsUintIndices = supportsUintIndices,
                    )
                }
            sharedPool.attachGlesPacked(key, faces, packed)
            return packed.mapNotNull { GlesGeometryBuilder.uploadPacked(it, dynamicUsage = false, isEs3 = isEs3) }
        }
        val uploaded =
            faces.flatMap {
                GlesGeometryBuilder.uploadRiggedFaces(
                    it,
                    maxBoneIndex,
                    isEs3 = isEs3,
                    scratchPool = sharedPool.geometryScratchPool,
                    supportsUintIndices = supportsUintIndices,
                )
            }
        sharedPool.consumeGeometryAfterGpuUpload(key, keepCpuFacesForSkinning = false)
        return uploaded
    }

    private fun updateRiggedPose(
        d: GlesDrawnObject,
        skin: LlMesh.MeshSkin,
        pose: AvatarPose,
        rawFaces: List<MeshFace?>?,
    ): Boolean = updateGlesRiggedPoseInPlace(
        d = d,
        skin = skin,
        pose = pose,
        rawFaces = rawFaces,
        flattenBonePalette = avatarTracker::flattenBonePalette,
        boundsScratch = posedBoundsScratch,
        updateStaticVertices = { buf, face ->
            val _ = GlesGeometryBuilder.updateStaticVertices(
                buf,
                face,
                scratchPool = sharedPool.geometryScratchPool,
            )
        },
        cpuSkinScratch = cpuSkinScratch,
        updateStaticVerticesRaw = glesFlexiVertexUploader,
    )

    private fun updateObjectTransform(
        d: GlesDrawnObject,
        o: SimObject,
        pos: Vec3,
        rot: Quat,
        ownerAv: SimObject?,
        attachRoot: SimObject?,
        nowNanos: Long? = null,
    ) {
        updateGlesObjectTransform(
            d = d,
            o = o,
            pos = pos,
            rot = rot,
            ownerAv = ownerAv,
            attachRoot = attachRoot,
            avatarTracker = avatarTracker,
            scene = session.scene,
            attachmentScratch = attachmentTransformScratch,
            txScratch = scratchTx,
            nowNanos = nowNanos,
        )
    }

    private fun stepDynamicGeometry(
        dt: Float,
        nowNanos: Long,
        skinDistances: WorldRenderOptimization.AvatarSkinDistances = resolveAvatarSkinDistances(),
    ) {
        val effectsBudget = resolveEffectsBudget()
        val drawCacheInvalidated =
            GlesDynamicGeometryStepper.step(
                drawn = drawn,
                animatedDrawnIds = animatedDrawnIds,
                flexDrawnIds = flexDrawnIds,
                scene = session.scene,
                avatarTracker = avatarTracker,
                dt = dt,
                nowNanos = nowNanos,
                elapsedSeconds = elapsedSeconds,
                updateObjectTransform = { d, o, pos, rot, ownerAv, attachRoot ->
                    updateObjectTransform(d, o, pos, rot, ownerAv, attachRoot, nowNanos = nowNanos)
                },
                updateRiggedPose = ::updateRiggedPose,
                updateStaticVertices = { buf, face ->
                    val _ = GlesGeometryBuilder.updateStaticVertices(
                        buf,
                        face,
                        scratchPool = sharedPool.geometryScratchPool,
                    )
                },
                camPos = camPos,
                maxSkinDistance = skinDistances.cpuDistanceMeters,
                maxGpuSkinDistance = skinDistances.gpuDistanceMeters,
                frustumCuller = frustumCuller,
                frameIndex = flexiFrameCounter++,
                flexiStepDivisor = effectsBudget.flexiStepDivisor,
                maxFlexiDistance = effectsBudget.maxFlexiDistanceMeters,
                flexiScratch = flexiScratch,
                updateStaticVerticesRaw = glesFlexiVertexUploader,
                ownerTransformCache = ownerTransformCache,
                onDynamicShadowMotion = markSunShadowSceneMotionDirty,
                onTransparentSortDirty = retainedDrawCache::invalidateTransparentSort,
                windDir = SharedFlexiblePrimPolicy.resolveWorldWindDir(latestWeatherFrame),
                cpuSkinScratch = cpuSkinScratch,
                posedBoundsScratch = posedBoundsScratch,
                updateRiggedVertices = { buf, face, maxBoneIndex ->
                    val _ = GlesGeometryBuilder.updateRiggedVertices(
                        buffer = buf,
                        face = face,
                        maxBoneIndex = maxBoneIndex,
                        scratchPool = sharedPool.geometryScratchPool,
                    )
                },
            )
        if (drawCacheInvalidated) retainedDrawCache.invalidate()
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

    private fun syncLights(eye: Vec3) {
        val entries = ArrayList<GlesLightSceneEntry>()
        for (o in session.scene.lightObjects()) {
            val l = o.light ?: continue
            val wt = session.scene.worldTransform(o) ?: continue
            entries += GlesLightSceneEntry(
                localId = o.localId,
                position = wt.first,
                rotation = wt.second,
                scale = o.scale,
                light = l,
                lightImage = o.lightImage,
            )
        }
        val effectsBudget = resolveEffectsBudget()
        val maxLights = resolveGlesMaxPointLights(
            maxGlesLocalLights = effectsBudget.maxGlesLocalLights,
            isEs3 = useEs3Pipeline,
            deviceTier = deviceTier,
        )
        // Client-only studio portrait light, resolved exactly as the
        // Filament renderer resolves it (same placement, color
        // temperature and thermal cap); it reserves one point-light
        // slot ahead of prim lights. A zero light budget emits no
        // studio light and must not claim a thermal cap.
        val pose = lastCameraPose
        val resolvedStudio = if (maxLights > 0) {
            StudioLight.resolve(
                state = cinematicLook.studioLight,
                eye = pose.eye,
                forward = pose.center - pose.eye,
                up = pose.up,
                thermalThrottling = appliedThermalTier != ThermalHeadroomTier.NORMAL,
            )
        } else {
            null
        }
        _studioLightThermalCapActive.value = resolvedStudio?.thermallyCapped == true
        val texCache = textures
        val resolvedProjectors =
            resolveGlesSpotProjectors(
                entries = entries,
                eye = eye,
                effectsBudget = effectsBudget,
                isEs3 = useEs3Pipeline,
                resolveTexture = { texId ->
                    val resident = texCache?.peekResident(texId, allowCompactRgb565 = false)
                    if (resident != null && resident.glId != 0 && resident.width > 0) {
                        GlesProjectorTextureHandle(
                            glId = resident.glId,
                            width = resident.width,
                            flipY = resident.isTopDown,
                        )
                    } else {
                        null
                    }
                },
            )
        if (texCache != null && effectsBudget.allowProjectorPrefetch) {
            for (texId in resolvedProjectors.prefetchTextureIds) {
                val _ = texCache.get(texId, highPriority = false, allowCompactRgb565 = false)
            }
        }
        val candidates = ArrayList<Pair<Long, GlesLightUniform>>(entries.size)
        for (entry in entries) {
            val l = entry.light
            if (l.radius <= 0.05f || l.intensity <= 0.01f) continue
            if (entry.localId in resolvedProjectors.activeLocalIds) continue
            candidates += entry.localId to
                GlesLightUniform(
                    x = entry.position.x,
                    y = entry.position.y,
                    z = entry.position.z,
                    radius = l.radius,
                    r = l.colorR,
                    g = l.colorG,
                    b = l.colorB,
                    intensity = l.intensity,
                    falloff = l.falloff,
                )
        }
        val selected =
            LocalLightBudgeter.selectTopLights(
                candidates = candidates,
                cameraPos = eye,
                maxLights = if (resolvedStudio != null) (maxLights - 1).coerceAtLeast(0) else maxLights,
                maxRangeMeters = effectsBudget.maxLightRangeMeters,
                idOf = { it.first },
                posOf = { Vec3(it.second.x, it.second.y, it.second.z) },
                radiusOf = { it.second.radius },
                intensityOf = { it.second.intensity },
            )
        activeLights.clear()
        activeLights += mergeGlesStudioLight(
            selected = selected.map { it.second },
            studio = resolvedStudio?.let { glesStudioLightUniform(it) },
            maxLights = maxLights,
        )
        val _ = packGlesPointLightUniforms(
            lights = activeLights,
            posRangeOut = lightPosRangeBuf,
            colorFalloffOut = lightColorIntBuf,
            maxLights = maxLights,
        )
        activeProjectors.clear()
        activeProjectors += resolvedProjectors.projectors
        projectorUniformBuffers.pack(activeProjectors)
    }

    private fun syncWaterPrims(nowMs: Long) {
        val prevHidden = waterHiddenLocalIds
        val effectiveFilter =
            resolveEffectiveGlesRenderFilter(renderDebugFilter, cinematicLook.isolateSelfOnly, ownLocalId)
        if (!effectiveFilter.showWater || effectiveFilter.isolatedLocalId != null) {
            waterPrimSyncCache.clear()
            waterPrimRenderer.sync(emptyList(), isEs3 = useEs3Pipeline, displacers = emptyList())
            waterHiddenLocalIds = emptySet()
            if (prevHidden.isNotEmpty()) retainedDrawCache.invalidate()
            return
        }
        val waterMap = session.waterPrims.value
        val result = waterPrimSyncCache.reconcile(
            nowMs = nowMs,
            waterPrims = waterMap,
            scene = session.scene,
            structuralVersion = session.scene.structuralVersion,
            meshDecodeVersion = meshes.decodeCompletionVersion,
            sculptDecodeVersion = sculpts.completionVersion,
            eepWater = latestEnvSample.water,
            eye = lastCameraPose.eye,
            drawDistanceMeters = effectiveDrawDistanceMeters(),
            lodFactor = lodFactor,
            deviceTier = deviceTier,
            budgetTier = currentBudget.tier,
            batterySaver = effectiveBatterySaver,
            resolveAssetFaces = ::cpuFacesForPick,
        )
        when (result) {
            SharedWaterPrimSyncCache.ReconcileResult.Throttled -> return

            is SharedWaterPrimSyncCache.ReconcileResult.Updated -> {
                val entries = ArrayList<GlesWaterPrimRenderer.Entry>(result.waterEntries.size)
                for (planned in result.waterEntries) {
                    entries += GlesWaterPrimRenderer.Entry(
                        plan = planned.plan,
                        geometry = planned.geometry,
                        rotation = planned.rotation,
                        walls = planned.walls,
                        underwater = planned.underwater,
                    )
                }
                waterPrimRenderer.sync(entries, isEs3 = useEs3Pipeline, displacers = result.displacers)
                waterHiddenLocalIds = result.hiddenLocalIds
                if (result.hiddenLocalIds != prevHidden) retainedDrawCache.invalidate()
            }
        }
    }

    private val particleBatches = ParticleBatchSet()
    private var cachedMuteEntries: List<app.linkpoint.core.model.MuteEntry>? = null
    private var cachedMutedParticleIds: Set<UUID> = emptySet()

    private fun resolveMutedParticleIds(entries: List<app.linkpoint.core.model.MuteEntry>): Set<UUID> {
        if (entries === cachedMuteEntries) return cachedMutedParticleIds
        val resolved = SharedParticleStepCoordinator.resolveMutedParticleIds(entries)
        cachedMuteEntries = entries
        cachedMutedParticleIds = resolved
        return resolved
    }

    private fun stepParticles(dt: Float) {
        val effectsBudget = resolveEffectsBudget()
        val effectiveMaxParticles = if (griefPanicShieldActive || safeArrivalOverrideActive) 0 else effectsBudget.maxParticles
        val effectiveFilter =
            resolveEffectiveGlesRenderFilter(renderDebugFilter, cinematicLook.isolateSelfOnly, ownLocalId)
        val activeCubemapEye = activeFrameCubemapToken.pose?.eye
        val eyeX = activeCubemapEye?.x ?: camPos[0]
        val eyeY = activeCubemapEye?.y ?: camPos[1]
        val eyeZ = activeCubemapEye?.z ?: camPos[2]
        val result = particleStepCoordinator.step(
            dt = dt,
            scene = session.scene,
            camX = eyeX,
            camY = eyeY,
            camZ = eyeZ,
            drawDistanceMeters = effectiveDrawDistanceMeters(),
            filter = effectiveFilter,
            isMouselook = cameraRig.mode == CameraMode.MOUSELOOK,
            maxParticles = effectiveMaxParticles,
            particleStepDivisor = effectsBudget.particleStepDivisor,
            frustumCuller = frustumCuller,
            assetBlacklist = assetBlacklist,
            ownLocalId = ownLocalId,
            selfUuid = session.selfId,
            isJellyDolled = avatarTracker::isJellyDolled,
            attachmentWorldTransform = { ownerAvatar, avPos, avRot, attachRoot, o ->
                avatarTracker.attachmentWorldTransform(
                    ownerAvatar,
                    avPos,
                    avRot,
                    attachRoot,
                    o,
                    session.scene,
                    isRigged = drawn[o.localId]?.isRiggedAttachment == true,
                    isAnimesh = drawn[o.localId]?.isAnimesh == true || session.scene.animeshRoot(o) != null,
                )?.let { it.first to it.second }
            },
            outBatches = particleBatches,
            mouselookSelfVisibility = mouselookSelfVisibilitySnapshot,
            isHeadRiggedMesh = meshes::peekIsHeadRigged,
            onSpritesEmitted = { textureId, d2 ->
                if (textureId != FaceAppearance.NULL_ID &&
                    textureId != FaceAppearance.BLANK_ID &&
                    textures?.peekResident(textureId) == null
                ) {
                    textures?.enqueuePriority(
                        textureId,
                        PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                        d2,
                        targetMaxDimension = 256,
                        highPriority = false,
                    )
                }
            },
            griefGuard = griefGuard,
            wind = SharedParticleStepCoordinator.resolveParticleWind(latestWeatherFrame),
            mutedParticleIds = resolveMutedParticleIds(session.muteList.value),
        )
        if (particleBatches.isNotEmpty) {
            sharedPool.pumpAsyncStreams(textureFetcher)
            textures?.drainPriorityQueueAndCollectUploaded(maxItems = 4)
        }
        stats = stats.copy(particles = result.totalSprites)
    }

    private fun renderFrame(frameTimeNanos: Long) {
        val lib = shaders ?: return
        frameCounters.reset()
        godRaysExecutedThisFrame = false
        refractionCapturedThisFrame = false
        val animNowNanos = if (freezeFrameEnabled && lastSimFrameNanos != 0L) lastSimFrameNanos else frameTimeNanos
        currentAnimNowNanos = animNowNanos
        val activeShadowDetail = if (softwareRendererCaps.allowShadowMaps) shadowDetail else 0
        lib.beginFrame(softwareRendererCaps.maxShaderCompilesPerFrame)
        uniformBuffers.beginFrame()
        lib.updateWarmupPolicy(deviceTier = deviceTier, shadowDetail = activeShadowDetail)
        if (lib.updateShaderProfile(deviceTier)) {
            drawShadowState.reset()
        }
        val tex = textures ?: return
        val env = envPasses ?: return
        val post = postBloomPass
        val aurora = latestAuroraFrame

        sharedPool.pumpAsyncStreams(textureFetcher)
        val preUploaded = tex.drainPriorityQueueAndCollectUploaded(currentBudget.maxUploadsPerFrame)
        if (preUploaded.isNotEmpty()) {
            hudPass?.markTexturesDirty()
        }
        val matVersion = materialFetcher?.completionVersion ?: 0L
        val legacyMatVersion = legacyMaterialFetcher?.completionVersion ?: 0L
        if (matVersion != lastBomMaterialVersion) {
            val bomHiddenChanged = avatarTracker.refreshHiddenClassicSlots(
                session.scene,
                drawn.keys,
                readyAttachmentsVersion = readyAttachmentsVersion,
                materialVersion = matVersion,
                baseColorResolver = ::resolveBaseColorNoFetch,
                faceCountLookup = attachmentFaceCountLookup,
                pbrFaceVisibleResolver = ::isPbrFaceVisibleNoFetch,
                isRiggedLookup = attachmentIsRiggedLookup,
            ).isNotEmpty()
            lastBomMaterialVersion = matVersion
            if (bomHiddenChanged) {
                retainedDrawCache.invalidate()
            }
        }
        if (shouldInvalidateDrawCacheForTextures(
                textureUpdateRequiresRebuild = false,
                hasPendingDrawTextures = hasPendingDrawTextures,
                materialVersion = matVersion,
                lastMaterialVersion = lastMaterialCompletionVersion,
                legacyMaterialVersion = legacyMatVersion,
                lastLegacyMaterialVersion = lastLegacyMaterialCompletionVersion,
            )
        ) {
            retainedDrawCache.invalidate()
        }
        lastMaterialCompletionVersion = matVersion
        lastLegacyMaterialCompletionVersion = legacyMatVersion
        val currentSplitSpecularReadyGeneration = splitSpecularPackCache.readyGeneration
        if (currentSplitSpecularReadyGeneration != lastSplitSpecularReadyGeneration) {
            lastSplitSpecularReadyGeneration = currentSplitSpecularReadyGeneration
            retainedDrawCache.invalidate()
        }
        val currentHighlightTransparent = renderDebugFilter.highlightTransparent
        if (currentHighlightTransparent != lastHighlightTransparent) {
            lastHighlightTransparent = currentHighlightTransparent
            retainedDrawCache.invalidate()
        }
        val currentSecondaryMapsAllowed = currentBudget.allowSecondaryMaterialMaps
        if (currentSecondaryMapsAllowed != lastSecondaryMapsAllowed) {
            lastSecondaryMapsAllowed = currentSecondaryMapsAllowed
            retainedDrawCache.invalidate()
        }
        val currentPbrMaterialsEnabled = pbrMaterialsEnabled
        if (currentPbrMaterialsEnabled != lastPbrMaterialsEnabled) {
            lastPbrMaterialsEnabled = currentPbrMaterialsEnabled
            retainedDrawCache.invalidate()
            hudPass?.pbrMaterialsEnabled = currentPbrMaterialsEnabled
            hudPass?.markTexturesDirty()
        }
        val drawListStartNs = System.nanoTime()

        // Step tracked LOADING / REVEALING avatars before getOrRebuild without scanning non-avatar
        // objects, and intersect preUploaded UUIDs with pendingTextureIndex so only affected
        // objects are patched in place.
        scratchAffectedObjectIds.clear()
        stepAvatarReveals(tex, scratchAffectedObjectIds)
        if (preUploaded.isNotEmpty()) {
            val _ = pendingTextureIndex.collectAffectedObjects(preUploaded, scratchAffectedObjectIds)
        }
        // Particle, HUD, terrain, prewarm and direct get paths share the same cache.
        // They can upload a previously missing world texture without returning its UUID here.
        val _ = pendingTextureIndex.collectRecordedUploads(scratchAffectedObjectIds)
        if (scratchAffectedObjectIds.isNotEmpty() && !retainedDrawCache.isDirty) {
            rebuildAffectedObjects(
                tex = tex,
                affectedIds = scratchAffectedObjectIds,
                abortWhenCacheDirty = true,
            ) { id, items ->
                val _ = retainedDrawCache.replaceObjectItems(id, items)
            }
            hasPendingDrawTextures =
                pendingTextureIndex.isNotEmpty || hasPendingMaterialsInBuild || tex.uploadsDeferredThisFrame
        }

        @Suppress("ktlint:standard:multiline-expression-wrapping")
        val buckets = retainedDrawCache.getOrRebuild(
            sceneVersion = session.scene.structuralVersion,
            glowOn = glowOn,
            camX = camPos[0],
            camY = camPos[1],
            camZ = camPos[2],
            hasPendingTextures = false,
        ) {
            isBuildingDrawItems = true
            try {
                val pending = buildDrawItems(tex)
                val postUploaded = if (pending && tex.canAcceptForegroundUpload()) {
                    sharedPool.pumpAsyncStreams(textureFetcher)
                    tex.drainPriorityQueueAndCollectUploaded(currentBudget.maxUploadsPerFrame)
                } else {
                    emptySet()
                }
                // A later object's direct get can also upload a texture needed by an earlier
                // object in this same draw-list build, even when the foreground budget is spent.
                scratchAffectedObjectIds.clear()
                val matchedDrain = pendingTextureIndex.collectAffectedObjects(postUploaded, scratchAffectedObjectIds)
                val matchedNotification = pendingTextureIndex.collectRecordedUploads(scratchAffectedObjectIds)
                if (matchedDrain || matchedNotification) {
                    rebuildAffectedObjects(
                        tex = tex,
                        affectedIds = scratchAffectedObjectIds,
                        abortWhenCacheDirty = false,
                    ) { id, items ->
                        spliceObjectItemsInScratch(scratchDrawItems, id, items)
                    }
                }
                hasPendingDrawTextures =
                    pendingTextureIndex.isNotEmpty || hasPendingMaterialsInBuild || tex.uploadsDeferredThisFrame
                scratchDrawItems
            } finally {
                isBuildingDrawItems = false
            }
        }
        frameSyncPhaseNs += (System.nanoTime() - drawListStartNs).coerceAtLeast(0L)

        val lookSnap = cinematicLook
        val splitAvailability = CinematicLook.resolveLiveSplitWipeAvailability(
            batterySaverEnabled = effectiveBatterySaver,
            thermalThrottling = appliedThermalTier != ThermalHeadroomTier.NORMAL,
            stereoPreviewEnabled = stereoPreviewEnabled,
            isFilamentBackend = false,
            capturingPanorama = activeFrameCubemapToken.pose != null,
            isGles3PostProcessSupported = useEs3Pipeline && post?.isFboBroken != true,
            deviceTier = deviceTier,
            gpuOverloadedOrConserve = framePacing.isGpuOverloaded ||
                currentBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE,
        )
        val resolvedGrade = resolveEffectiveGlesCinematicGrade(
            look = lookSnap,
            comparison = cinematicLookComparison,
            liveSplitWipeAllowed = splitAvailability.available,
            sky = latestEnvSample.sky,
        )
        val grade = resolvedGrade.activeGrade
        val effectiveFilter = resolveEffectiveGlesRenderFilter(renderDebugFilter, lookSnap.isolateSelfOnly, ownLocalId)
        val studioOverride = lookSnap.studioBackdrop.overridesWorldSky
        val clearRgb = resolveGlesClearColor(lookSnap.studioBackdrop, lighting.sky)

        val es3Pipeline = useEs3Pipeline
        val primaryProjector = activeProjectors.firstOrNull()?.projector
        val secondaryProjector = activeProjectors.getOrNull(1)?.projector
        val sunShadowPrograms = resolveGlesSunShadowPrograms(
            lib = lib,
            isEs3 = es3Pipeline,
            shadowDetail = activeShadowDetail,
            batterySaverEnabled = effectiveBatterySaver,
            sunCascadeReduction = currentBudget.sunCascadeReduction,
            gpuOverloaded = framePacing.isGpuOverloaded,
            deviceTier = deviceTier,
        )
        val shadowRenderTerrain = effectiveFilter.showTerrain && effectiveFilter.isolatedLocalId == null
        val mainShadowOpaqueItems = reflectionCulling.filterMainOpaque(buckets.opaque)
        env.renderSunShadowMap(
            depthProgram = sunShadowPrograms.depth,
            riggedDepthProgram = sunShadowPrograms.riggedDepth,
            maskedDepthProgram = sunShadowPrograms.maskedDepth,
            maskedRiggedDepthProgram = sunShadowPrograms.maskedRiggedDepth,
            depthInstancedProgram = sunShadowPrograms.depthInstanced,
            maskedDepthInstancedProgram = sunShadowPrograms.maskedDepthInstanced,
            whiteTextureId = tex.whiteTextureId,
            elapsedSeconds = elapsedSeconds,
            nowNanos = animNowNanos,
            uniformBuffers = uniformBuffers,
            uboReady = es3Pipeline && uniformBuffers.isReady,
            opaqueItems = mainShadowOpaqueItems,
            lighting = lighting,
            focusPos = lastCameraPose.center,
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            shadowDetail = activeShadowDetail,
            shadowResolutionScale = shadowResolutionScale,
            batterySaverEnabled = effectiveBatterySaver,
            renderTerrain = shadowRenderTerrain,
            sunCascadeReduction = currentBudget.sunCascadeReduction,
            gpuOverloaded = framePacing.isGpuOverloaded,
            deviceTier = deviceTier,
            structuralVersion = session.scene.structuralVersion,
            hasDynamicSceneMotion = sunShadowSceneMotionDirty,
            counters = frameCounters,
        )
        if (env.shadowRedrawnThisFrame || !env.shadowActiveThisFrame) {
            sunShadowSceneMotionDirty = false
        }
        val projectorShadowPrograms =
            if (sunShadowPrograms.depth != null) {
                sunShadowPrograms
            } else {
                resolveGlesProjectorShadowPrograms(
                    lib = lib,
                    isEs3 = es3Pipeline,
                    hasActiveProjector = primaryProjector != null,
                    shadowDetail = activeShadowDetail,
                    batterySaverEnabled = effectiveBatterySaver,
                    gpuOverloaded = framePacing.isGpuOverloaded,
                    allowSpotShadows = currentBudget.allowSpotShadows,
                    sunCascadeReduction = currentBudget.sunCascadeReduction,
                    deviceTier = deviceTier,
                )
            }
        env.renderProjectorShadowMap(
            depthProgram = projectorShadowPrograms.depth,
            riggedDepthProgram = projectorShadowPrograms.riggedDepth,
            maskedDepthProgram = projectorShadowPrograms.maskedDepth,
            maskedRiggedDepthProgram = projectorShadowPrograms.maskedRiggedDepth,
            depthInstancedProgram = projectorShadowPrograms.depthInstanced,
            maskedDepthInstancedProgram = projectorShadowPrograms.maskedDepthInstanced,
            whiteTextureId = tex.whiteTextureId,
            elapsedSeconds = elapsedSeconds,
            nowNanos = animNowNanos,
            uniformBuffers = uniformBuffers,
            uboReady = es3Pipeline && uniformBuffers.isReady,
            opaqueItems = mainShadowOpaqueItems,
            primaryProjector = primaryProjector,
            secondaryProjector = secondaryProjector,
            shadowDetail = activeShadowDetail,
            shadowResolutionScale = shadowResolutionScale,
            batterySaverEnabled = effectiveBatterySaver,
            renderTerrain = shadowRenderTerrain,
            allowSpotShadows = currentBudget.allowSpotShadows,
            sunCascadeReduction = currentBudget.sunCascadeReduction,
            gpuOverloaded = framePacing.isGpuOverloaded,
            deviceTier = deviceTier,
            structuralVersion = session.scene.structuralVersion,
            hasDynamicSceneMotion = projectorShadowSceneMotionDirty,
            counters = frameCounters,
        )
        if (env.projectorShadowRedrawnThisFrame || !env.projectorShadowActiveThisFrame) {
            projectorShadowSceneMotionDirty = false
        }
        projectorUniformBuffers.packShadow(
            enabled = es3Pipeline && env.projectorShadowActiveThisFrame && env.projectorShadowMapTexId != 0,
            viewProj = env.projectorShadowViewProjMatrix,
            shadowMapTexId = env.projectorShadowMapTexId,
            shadowMapSize = env.projectorShadowMapSize,
            activeSlotCount = env.projectorShadowActiveSlotCount,
        )

        val cubemap = activeFrameCubemapToken.pose
        val frameEffectsBudget = resolveEffectsBudget()
        val frameBeaconCuller = if (cubemap != null) null else frustumCuller
        val frameBeaconPose = cubemap ?: lastCameraPose
        val frameCategoryBeacons =
            if (effectiveFilter.hasActiveCategoryBeacons) {
                val effectiveBeaconRangeMeters =
                    minOf(effectiveFilter.beaconRangeMeters, effectiveDrawDistanceMeters()).coerceAtLeast(0f)
                categoryBeaconCollector.collect(
                    scene = session.scene,
                    cameraPosX = frameBeaconPose.eye.x,
                    cameraPosY = frameBeaconPose.eye.y,
                    cameraPosZ = frameBeaconPose.eye.z,
                    cameraLookAtX = frameBeaconPose.center.x,
                    cameraLookAtY = frameBeaconPose.center.y,
                    cameraLookAtZ = frameBeaconPose.center.z,
                    enabledCategoryMask = effectiveFilter.enabledBeaconCategoryMask,
                    maxRangeMeters = effectiveBeaconRangeMeters,
                    maxBeacons = frameEffectsBudget.maxCategoryBeacons,
                    refreshIntervalNs = frameEffectsBudget.categoryBeaconRefreshIntervalNs,
                    nowNanos = lastFrameNanos,
                    frustumCuller = frameBeaconCuller,
                    columnHeightMeters = CATEGORY_BEACON_HEIGHT_METERS,
                    columnHalfWidthMeters = effectiveFilter.beaconWidthMeters,
                )
            } else {
                categoryBeaconCollector.clear()
                emptyList()
            }
        if (cubemap != null) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glClearColor(clearRgb[0], clearRgb[1], clearRgb[2], 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
            GLES20.glEnable(GLES20.GL_DEPTH_TEST)
            GLES20.glDepthFunc(GLES20.GL_LESS)
            val side = minOf(viewportWidth, viewportHeight).coerceAtLeast(1)
            val x0 = (viewportWidth - side) / 2
            val y0 = (viewportHeight - side) / 2
            renderWorldViewport(
                x0,
                y0,
                side,
                side,
                cubemap,
                90f,
                1f,
                lib,
                tex,
                env,
                buckets,
                aurora,
                post,
                effectiveFilter = effectiveFilter,
                studioOverride = studioOverride,
                studioBackdrop = lookSnap.studioBackdrop,
                sceneClearRgb = clearRgb,
                directToneMap = true,
                categoryBeacons = frameCategoryBeacons,
                allowScreenSpaceOverlays = false,
            )
            val cubemapViewFogEnabled = aurora.skyFogDensity > 0f || lighting.fogDensity > 0f
            lastPostPassTelemetry.update(
                usePostComposite = false,
                toneMapper = grade.toneMapper,
                runBloom = false,
                appliedBloomStrength = 0f,
                bloomLevels = 0,
                godRaysActive = godRaysExecutedThisFrame,
                godRaysStrength = aurora.godRaysStrength,
                refractionPassActive = refractionCapturedThisFrame,
                bloomHighlightClamp = 0f,
                viewFogEnabled = cubemapViewFogEnabled,
                viewFogIblColor = cubemapViewFogEnabled && dynamicSkyIbl && aurora.skyFogDensity > 0f,
            )
        } else if (isEffectiveStereoPreviewActive()) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glClearColor(clearRgb[0], clearRgb[1], clearRgb[2], 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
            GLES20.glEnable(GLES20.GL_DEPTH_TEST)
            GLES20.glDepthFunc(GLES20.GL_LESS)
            val halfW = viewportWidth / 2
            val stereoAspect = halfW.toFloat() / viewportHeight.coerceAtLeast(1)
            val (leftEye, rightEye) =
                lastStereoEyes ?: cameraRig.resolveStereoEyes(
                    Vec3(targetX, targetY, targetZ),
                    avatarEyeHeight = lastAvatarEyeHeight,
                    headTrackingPaused = stereoHeadTrackingPaused,
                ).also { lastStereoEyes = it }
            renderWorldViewport(
                0,
                0,
                halfW,
                viewportHeight,
                leftEye,
                fovDegrees,
                stereoAspect,
                lib,
                tex,
                env,
                buckets,
                aurora,
                post,
                effectiveFilter = effectiveFilter,
                studioOverride = studioOverride,
                studioBackdrop = lookSnap.studioBackdrop,
                sceneClearRgb = clearRgb,
                directToneMap = true,
                categoryBeacons = frameCategoryBeacons,
                allowScreenSpaceOverlays = false,
            )
            renderWorldViewport(
                halfW,
                0,
                viewportWidth - halfW,
                viewportHeight,
                rightEye,
                fovDegrees,
                stereoAspect,
                lib,
                tex,
                env,
                buckets,
                aurora,
                post,
                effectiveFilter = effectiveFilter,
                studioOverride = studioOverride,
                studioBackdrop = lookSnap.studioBackdrop,
                sceneClearRgb = clearRgb,
                directToneMap = true,
                categoryBeacons = frameCategoryBeacons,
                allowScreenSpaceOverlays = false,
            )
            val stereoViewFogEnabled = aurora.skyFogDensity > 0f || lighting.fogDensity > 0f
            lastPostPassTelemetry.update(
                usePostComposite = false,
                toneMapper = grade.toneMapper,
                runBloom = false,
                appliedBloomStrength = 0f,
                bloomLevels = 0,
                godRaysActive = godRaysExecutedThisFrame,
                godRaysStrength = aurora.godRaysStrength,
                refractionPassActive = refractionCapturedThisFrame,
                bloomHighlightClamp = 0f,
                viewFogEnabled = stereoViewFogEnabled,
                viewFogIblColor = stereoViewFogEnabled && dynamicSkyIbl && aurora.skyFogDensity > 0f,
            )
        } else {
            if (lastStereoEyes != null) {
                lastStereoEyes = null
                attachedSurface?.invalidateVirtualNodes()
            }
            val isEs3 = useEs3Pipeline
            val fboBroken = post?.isFboBroken == true
            val profile = resolveActiveRenderResolutionProfile()
            val forceScaleUpdate = renderScaleDirty
            renderScaleDirty = false
            val targetScale =
                renderScaleController.update(
                    profile = profile,
                    isEs3 = isEs3,
                    fboBroken = fboBroken,
                    emaFrameTimeMs = currentBudget.emaFrameTimeMs,
                    targetFrameTimeMs = currentBudget.targetFrameTimeMs,
                    nowNanos = frameTimeNanos,
                    forceImmediate = forceScaleUpdate,
                )
            val thermalThrottling = isThermalThrottling
            val postProcessingSupported =
                isEs3 && !fboBroken && softwareRendererCaps.allowOffscreenPostProcessing && !pictureInPictureMode
            val allowOptionalPost = softwareRendererCaps.allowOffscreenPostProcessing &&
                isGlesOptionalPostAllowed(
                    batterySaverEnabled = effectiveBatterySaver,
                    deviceTier = deviceTier,
                    allowOptionalPostFx = currentBudget.allowOptionalPostFx,
                    gpuOverloaded = framePacing.isGpuOverloaded,
                    thermalThrottling = thermalThrottling,
                ) && !pictureInPictureMode
            val isScaled = softwareRendererCaps.allowOffscreenPostProcessing &&
                shouldUseGlesOffscreenScaledScene(
                    isEs3 = isEs3,
                    fboBroken = fboBroken,
                    targetScale = targetScale,
                    deviceTier = deviceTier,
                    fixedSurfaceScaled = surfaceScaleState.fixedSizeApplied,
                    allowOptionalPost = allowOptionalPost,
                )
            val resolvedQualityPost = resolveGlesQualityPostOptions(
                ssaoQuality = ssaoQuality,
                ssrEnabled = ssrEnabled,
                dynamicSkyIbl = dynamicSkyIbl,
                batterySaverEnabled = effectiveBatterySaver,
                thermalThrottling = thermalThrottling,
                allowOptionalPostFx = currentBudget.allowOptionalPostFx,
                deviceTier = deviceTier,
                gpuOverloaded = framePacing.isGpuOverloaded,
                postProcessingSupported = postProcessingSupported,
            )
            val activeSsaoQuality = resolvedQualityPost.ssaoQuality
            val activeSsrEnabled = resolvedQualityPost.ssrEnabled
            val activeAdaptiveExposure = adaptiveExposureEnabled
            val ssaoRequested = activeSsaoQuality != app.linkpoint.viewer.world.SsaoQuality.OFF
            val depthTexUnsupported = post?.isDepthTexUnsupported == true
            val gradeToneMapperActive =
                grade.toneMapper != ToneMapperCurve.NEUTRAL ||
                    (resolvedGrade.splitWipeEnabled && resolvedGrade.referenceGrade?.let { it.toneMapper != ToneMapperCurve.NEUTRAL } == true)
            val postBloomProgram = resolveGlesOffscreenPostProgram(
                lib = lib,
                isEs3 = isEs3,
                fboBroken = fboBroken,
                bloomEnabled = aurora.bloomEnabled,
                gradeActive = grade.active || (resolvedGrade.splitWipeEnabled && resolvedGrade.referenceGrade?.active == true),
                allowOptionalPost = allowOptionalPost,
                ssaoActive = ssaoRequested,
                ssrEnabled = activeSsrEnabled,
                adaptiveExposureActive = activeAdaptiveExposure,
                depthTexUnsupported = depthTexUnsupported,
                toneMapperActive = gradeToneMapperActive,
                adaptiveExposureEv = adaptiveExposureEv,
            )
            val wantOffscreenPost = postBloomProgram != null
            val wantBloom = wantOffscreenPost && aurora.bloomEnabled
            val wantDofDepth = wantOffscreenPost &&
                (grade.dofEnabled || (resolvedGrade.splitWipeEnabled && resolvedGrade.referenceGrade?.dofEnabled == true))
            val wantSsao = wantOffscreenPost && ssaoRequested
            val wantSsr = wantOffscreenPost && activeSsrEnabled
            val wantWaterRefraction = shouldUseGlesWaterRefraction(
                isEs3 = isEs3,
                fboBroken = fboBroken,
                allowOptionalPost = allowOptionalPost,
                deviceTier = deviceTier,
                allowWaterRefractionBudget = currentBudget.allowWaterRefraction,
                showWater = effectiveFilter.showWater,
                isolatedLocalId = effectiveFilter.isolatedLocalId,
            )
            val wantParticleSoftDepth = shouldUseGlesParticleSoftDepthFade(
                isEs3 = isEs3,
                fboBroken = fboBroken,
                depthTexUnsupported = depthTexUnsupported,
                allowOffscreenPostProcessing = softwareRendererCaps.allowOffscreenPostProcessing,
                pictureInPictureMode = pictureInPictureMode,
                hasActiveParticles = particleBatches.isNotEmpty,
                deviceTier = deviceTier,
                batterySaverEnabled = effectiveBatterySaver,
                conserveBudget = currentBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                allowOptionalPostFx = currentBudget.allowOptionalPostFx,
                gpuOverloaded = framePacing.isGpuOverloaded,
                thermalThrottling = thermalThrottling,
            )
            val wantOffscreenScene = wantOffscreenPost || isScaled || wantWaterRefraction || wantParticleSoftDepth
            val (sceneW, sceneH) = resolveGlesOffscreenSceneDimensions(
                viewportWidth = viewportWidth,
                viewportHeight = viewportHeight,
                targetScale = targetScale,
                wantOffscreenScene = wantOffscreenScene,
                fixedSurfaceScaled = surfaceScaleState.fixedSizeApplied,
            )
            val usingOffscreen =
                post?.beginScenePass(
                    sceneWidth = sceneW,
                    sceneHeight = sceneH,
                    wantOffscreenScene = wantOffscreenScene,
                    wantBloom = wantBloom,
                    wantDofDepth = wantDofDepth,
                    wantHdrColorTarget = wantOffscreenPost,
                    wantWaterRefraction = wantWaterRefraction,
                    wantSsao = wantSsao,
                    wantSsr = wantSsr,
                    wantParticleDepthSnapshot = wantParticleSoftDepth,
                ) == true
            val fixedSurfaceScaled = surfaceScaleState.fixedSizeApplied
            val effectiveScale =
                when {
                    fixedSurfaceScaled -> resolveGlesSurfaceScale(
                        deviceTier = deviceTier,
                        batterySaverEnabled = effectiveBatterySaver,
                        pictureInPictureMode = pictureInPictureMode,
                        thermalTier = appliedThermalTier,
                    )

                    usingOffscreen -> targetScale

                    else -> 1.0f
                }
            val dynamicResActive =
                (isEs3 && softwareRendererCaps.allowOffscreenPostProcessing && post?.isFboBroken != true && profile.enabled) ||
                    (fixedSurfaceScaled && effectiveScale < 0.999f)
            syncAppliedRenderScaleStats(scale = effectiveScale, dynamicResActive = dynamicResActive)

            val renderW = if (usingOffscreen) sceneW else viewportWidth
            val renderH = if (usingOffscreen) sceneH else viewportHeight
            val hdrColorTargetActive = usingOffscreen && post.isHdrColorTargetActive
            val usePostComposite =
                usingOffscreen &&
                    GlesPostBloomPass.resolvePostCompositeActive(
                        usingOffscreen = usingOffscreen,
                        wantOffscreenPost = wantOffscreenPost,
                        isHdrColorTargetActive = hdrColorTargetActive,
                    )
            val sceneColorSpace =
                GlesPostBloomPass.resolveSceneColorSpace(
                    usePostComposite = usePostComposite,
                    isHdrColorTargetActive = hdrColorTargetActive,
                )
            val activeClearRgb =
                resolveGlesClearColor(
                    lookSnap.studioBackdrop,
                    lighting.sky,
                    linearOutput = sceneColorSpace.linearOutput,
                )

            GLES20.glClearColor(activeClearRgb[0], activeClearRgb[1], activeClearRgb[2], 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
            GLES20.glEnable(GLES20.GL_DEPTH_TEST)
            GLES20.glDepthFunc(GLES20.GL_LESS)
            renderWorldViewport(
                0,
                0,
                renderW,
                renderH,
                lastCameraPose,
                fovDegrees,
                aspect,
                lib,
                tex,
                env,
                buckets,
                aurora,
                post,
                effectiveFilter = effectiveFilter,
                studioOverride = studioOverride,
                studioBackdrop = lookSnap.studioBackdrop,
                sceneClearRgb = activeClearRgb,
                directToneMap = sceneColorSpace.directToneMap,
                categoryBeacons = frameCategoryBeacons,
                allowScreenSpaceOverlays = true,
            )
            if (usePostComposite) {
                val liveDofTargetDistance = if (wantDofDepth) {
                    val dofGrade = if (grade.dofEnabled) grade else (resolvedGrade.referenceGrade ?: grade)
                    val cameraTargetDistance = CinematicLook.computeAutoFocusDistanceMeters(
                        pose = lastCameraPose,
                        fallbackMeters = dofGrade.dofFocusDistanceMeters,
                    )
                    val resolvedDistance = CinematicLook.resolveLiveDofFocusDistanceMeters(
                        grade = dofGrade,
                        cameraTargetDistanceMeters = cameraTargetDistance,
                    )
                    if (CinematicLook.shouldUpdateLiveDofFocusDistance(appliedDofFocusDistanceMeters, resolvedDistance)) {
                        appliedDofFocusDistanceMeters = resolvedDistance
                        _liveDofFocusDistanceMeters.value = resolvedDistance
                    }
                    appliedDofFocusDistanceMeters
                } else {
                    null
                }
                post.finishAndComposite(
                    program = postBloomProgram,
                    viewportWidth = viewportWidth,
                    viewportHeight = viewportHeight,
                    frame = aurora,
                    grade = grade,
                    cameraNear = CAMERA_NEAR,
                    cameraFar = CAMERA_FAR,
                    cameraTargetDistanceMeters = liveDofTargetDistance,
                    ssaoQuality = activeSsaoQuality,
                    ssrEnabled = activeSsrEnabled,
                    adaptiveExposureEnabled = activeAdaptiveExposure,
                    adaptiveExposureEv = adaptiveExposureEv,
                    fovDegrees = fovDegrees,
                    aspect = aspect,
                    counters = frameCounters,
                    referenceGrade = resolvedGrade.referenceGrade,
                    splitWipeEnabled = resolvedGrade.splitWipeEnabled,
                    splitWipeRatio = resolvedGrade.splitRatio,
                )
            } else if (usingOffscreen) {
                post.finishAndBlitToDefault(
                    viewportWidth = viewportWidth,
                    viewportHeight = viewportHeight,
                )
            }
            val glesViewFogEnabled = aurora.skyFogDensity > 0f || lighting.fogDensity > 0f
            val glesViewFogIblColor = glesViewFogEnabled && dynamicSkyIbl && aurora.skyFogDensity > 0f
            val livePostCompositeActive = usePostComposite && post.lastCompositeExecuted
            val liveBloomActive = livePostCompositeActive && post.lastBloomExecuted
            lastPostPassTelemetry.update(
                usePostComposite = livePostCompositeActive,
                toneMapper = grade.toneMapper,
                runBloom = liveBloomActive,
                appliedBloomStrength = if (livePostCompositeActive) post.lastAppliedBloomStrength else 0f,
                bloomLevels = if (livePostCompositeActive) post.lastBloomLevels else 0,
                godRaysActive = godRaysExecutedThisFrame,
                godRaysStrength = aurora.godRaysStrength,
                refractionPassActive = refractionCapturedThisFrame,
                bloomHighlightClamp = if (liveBloomActive) FilamentRenderPolicy.MAX_BLOOM_HIGHLIGHT_CLAMP else 0f,
                viewFogEnabled = glesViewFogEnabled,
                viewFogIblColor = glesViewFogIblColor,
            )
            if (!pictureInPictureMode && hudControls.canShowHud()) {
                val hudDrawStartNs = System.nanoTime()
                val hudChanged = glesTraceSection("Linkpoint.HudRender") {
                    hudPass?.syncAndDraw(
                        program = lib[GlesShaderProgramId.HUD],
                        visibleHudIds = effectiveVisibleHudIds,
                        transformFor = ::hudTransformFor,
                        elapsedSeconds = elapsedSeconds,
                        nowNanos = animNowNanos,
                        structuralVersion = session.scene.structuralVersion,
                        hudStateRevision = multiHudState.stateRevision,
                        materialCompletionVersion = matVersion,
                        legacyMaterialCompletionVersion = legacyMatVersion,
                        mediaFrameCreated = hudMediaFrameCreatedThisFrame,
                        allowStreamPoll = hudStreamPollAllowed,
                        counters = frameCounters,
                    ) == true
                }
                frameUiPhaseNs += (System.nanoTime() - hudDrawStartNs).coerceAtLeast(0L)
                if (hudChanged) {
                    attachedSurface?.invalidateVirtualNodes()
                }
            }
            hudMediaFrameCreatedThisFrame = false
            hudStreamPollAllowed = false
        }
        if (softwareRendererCaps.allowShaderWarmup) {
            if (lib.hasPendingDeferredPrograms) {
                val _ = lib.warmUpNext(GlesShaderLibrary.DEFAULT_WARMUP_PER_FRAME)
            } else if (useEs3Pipeline && uniformBuffers.isInstanceReady && lib.hasPendingInstancedPrograms) {
                val _ = lib.warmUpInstancedNext(GlesShaderLibrary.DEFAULT_WARMUP_PER_FRAME)
            }
        }
        val currentMaxBones = lib.maxBonesForRiggedMesh()
        if (lastAppliedMaxBonesSupported >= 0 && currentMaxBones != lastAppliedMaxBonesSupported) {
            forceSync = true
        }
    }

    private fun renderWorldViewport(
        vx: Int,
        vy: Int,
        vw: Int,
        vh: Int,
        pose: CameraPose,
        fov: Float,
        vpAspect: Float,
        lib: GlesShaderLibrary,
        tex: GlesTextureCache,
        env: GlesEnvironmentPasses,
        buckets: GlesDrawListBuckets<GlesMeshBuffer>,
        aurora: AuroraAtmosphereFrame,
        post: GlesPostBloomPass?,
        effectiveFilter: RenderDebugFilter,
        studioOverride: Boolean,
        studioBackdrop: StudioBackdropMode,
        sceneClearRgb: FloatArray,
        directToneMap: Boolean,
        categoryBeacons: List<CategoryBeacon>,
        allowScreenSpaceOverlays: Boolean = true,
    ) {
        GLES20.glViewport(vx, vy, vw, vh)
        viewCamPos[0] = pose.eye.x
        viewCamPos[1] = pose.eye.y
        viewCamPos[2] = pose.eye.z
        Matrix.setLookAtM(
            viewMat,
            0,
            pose.eye.x,
            pose.eye.y,
            pose.eye.z,
            pose.center.x,
            pose.center.y,
            pose.center.z,
            pose.up.x,
            pose.up.y,
            pose.up.z,
        )
        Matrix.perspectiveM(projMat, 0, fov, vpAspect.coerceAtLeast(0.1f), CAMERA_NEAR, CAMERA_FAR)
        Matrix.multiplyMM(viewProjMat, 0, projMat, 0, viewMat, 0)

        val es3Pipeline = useEs3Pipeline
        val instancingEnabled = es3Pipeline && uniformBuffers.isReady && uniformBuffers.isInstanceReady
        if (es3Pipeline && uniformBuffers.isReady) {
            uniformBuffers.uploadFrame(
                viewProj = viewProjMat,
                fogColor = aurora.skyFogHorizonColor,
                waterHeight = lighting.waterHeight,
                fogDensity = aurora.skyFogDensity,
                fogHeightFalloff = aurora.skyFogHeightFalloff,
                bloomStrength = aurora.bloomStrength,
                toneMapEnabled = if (directToneMap) 1f else 0f,
                fogInscatter = aurora.fogInscatterColor,
                waterFogColor = lighting.fogColor,
                waterFogDensity = lighting.fogDensity,
                waterFogKS = lighting.fogKS,
                camPos = viewCamPos,
                lightCount = activeLights.size,
                lightDir = lighting.lightDir,
                lightColor = lighting.lightColor,
                ambientColor = lighting.ambient,
                lightPosRange = lightPosRangeBuf,
                lightColorInt = lightColorIntBuf,
            )
        }

        val linearSceneOutput = !directToneMap
        val shaderTimeSeconds = wrapGlesShaderTime(elapsedSeconds)
        val allowOptionalPostForViewport =
            softwareRendererCaps.allowOffscreenPostProcessing &&
                isGlesOptionalPostAllowed(
                    batterySaverEnabled = effectiveBatterySaver,
                    deviceTier = deviceTier,
                    allowOptionalPostFx = currentBudget.allowOptionalPostFx,
                    gpuOverloaded = framePacing.isGpuOverloaded,
                    thermalThrottling = isThermalThrottling,
                )

        // 0. Optional half-resolution ES 3.0 planar water reflection pass (before main opaque rendering)
        val canRunPlanarReflection =
            GlesWaterPlanarReflectionPass.shouldRenderPlanarReflection(
                isEs3 = es3Pipeline,
                fboBroken = post?.isFboBroken == true,
                optionalPostAllowed = allowOptionalPostForViewport,
                pictureInPictureMode = pictureInPictureMode,
                stereoPreviewEnabled = stereoPreviewEnabled,
                cubemapOverrideActive = cubemapPoseOverride != null,
                showWater = effectiveFilter.showWater,
                isolatedLocalId = effectiveFilter.isolatedLocalId,
                cameraZ = viewCamPos[2],
                waterHeight = lighting.waterHeight,
            )
        val reflPass = waterReflectionPass
        if (reflPass != null) {
            if (!es3Pipeline || post?.isFboBroken == true || !allowOptionalPostForViewport ||
                pictureInPictureMode || !effectiveFilter.showWater
            ) {
                reflPass.releaseTargets()
            } else if (!canRunPlanarReflection) {
                reflPass.markSkippedThisFrame()
            } else if (reflPass.beginPass(vw, vh, wantHdrColorTarget = linearSceneOutput, restoreFbo = post?.activeSceneFboId ?: 0)) {
                val reflCamPos = reflectionCulling.reflCamPos
                val reflectionClipZ = reflectionCulling.prepareReflectionPassMatrices(viewMat, projMat, skyViewMat, viewCamPos, lighting.waterHeight)
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
                GLES20.glEnable(GLES20.GL_DEPTH_TEST)
                GLES20.glDepthFunc(GLES20.GL_LESS)
                GLES20.glDepthMask(true)
                if (es3Pipeline && uniformBuffers.isReady) {
                    uniformBuffers.uploadFrame(
                        viewProj = reflectionCulling.reflViewProjMat,
                        fogColor = aurora.skyFogHorizonColor,
                        waterHeight = lighting.waterHeight,
                        fogDensity = aurora.skyFogDensity,
                        fogHeightFalloff = aurora.skyFogHeightFalloff,
                        bloomStrength = aurora.bloomStrength,
                        toneMapEnabled = if (directToneMap) 1f else 0f,
                        fogInscatter = aurora.fogInscatterColor,
                        waterFogColor = lighting.fogColor,
                        waterFogDensity = lighting.fogDensity,
                        waterFogKS = lighting.fogKS,
                        camPos = reflCamPos,
                        lightCount = activeLights.size,
                        lightDir = lighting.lightDir,
                        lightColor = lighting.lightColor,
                        ambientColor = lighting.ambient,
                        lightPosRange = lightPosRangeBuf,
                        lightColorInt = lightColorIntBuf,
                        waterClipZ = reflectionClipZ,
                    )
                }
                GLES20.glFrontFace(GLES20.GL_CW)
                if (effectiveFilter.showSky && !studioOverride) {
                    env.drawSky(
                        lib[GlesShaderProgramId.SKY],
                        reflectionCulling.reflSkyViewProjMat,
                        shaderTimeSeconds,
                        aurora,
                        directToneMap = directToneMap,
                        allowAurora = false,
                        counters = frameCounters,
                    )
                }
                if (effectiveFilter.showTerrain && effectiveFilter.isolatedLocalId == null) {
                    env.drawTerrain(
                        lib[GlesShaderProgramId.TERRAIN],
                        reflectionCulling.reflViewProjMat,
                        lighting,
                        reflCamPos,
                        aurora,
                        linearOutput = linearSceneOutput,
                        frustumCuller = reflectionCulling.reflectionFrustumCuller,
                        maxDrawDistance = effectiveDrawDistanceMeters(),
                        uboReady = es3Pipeline && uniformBuffers.isReady,
                        lightCount = activeLights.size,
                        lightPosRange = lightPosRangeBuf,
                        lightColorInt = lightColorIntBuf,
                        projectors = activeProjectors,
                        projectorBuffers = projectorUniformBuffers,
                        counters = frameCounters,
                        skyIbl = skyIblManager,
                        iblAmbiance = localProbeAmbiance.currentAmbiance,
                        waterClipZ = reflectionClipZ,
                    )
                }
                GLES20.glDisable(GLES20.GL_BLEND)
                GLES20.glDepthMask(true)
                GLES20.glEnable(GLES20.GL_CULL_FACE)
                GLES20.glCullFace(GLES20.GL_BACK)
                val reflOpaque = reflectionCulling.filterReflectionOpaque(buckets.opaque)
                val reflOpaqueBatches = GlesDrawListPlanner.resolveOpaqueInstanceBatchesForPass(
                    sourceOpaque = buckets.opaque,
                    sourceBatches = buckets.opaqueBatches,
                    filteredOpaque = reflOpaque,
                    scratch = filteredOpaqueBatchScratch,
                    instancingEnabled = instancingEnabled,
                )
                val reflTransparent =
                    if (GlesWaterPlanarReflectionPass.shouldRenderTransparentReflections(
                            deviceTier = deviceTier,
                            gpuOverloaded = framePacing.isGpuOverloaded,
                            thermalThrottling = isThermalThrottling,
                            budgetTier = currentBudget.tier,
                        )
                    ) {
                        reflectionCulling.filterReflectionTransparent(buckets.transparent)
                    } else {
                        emptyList()
                    }
                offscreenReflectionPassActive = true
                try {
                    drawBucket(
                        reflOpaque,
                        lib,
                        tex,
                        env,
                        aurora,
                        directToneMap,
                        isTransparentPass = false,
                        cameraPos = reflCamPos,
                        viewProj = reflectionCulling.reflViewProjMat,
                        batches = reflOpaqueBatches,
                        counters = frameCounters,
                    )
                    if (reflTransparent.isNotEmpty()) {
                        GLES20.glEnable(GLES20.GL_BLEND)
                        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
                        GLES20.glDepthMask(false)
                        GLES20.glEnable(GLES20.GL_CULL_FACE)
                        GLES20.glCullFace(GLES20.GL_BACK)
                        try {
                            drawBucket(
                                reflTransparent,
                                lib,
                                tex,
                                env,
                                aurora,
                                directToneMap,
                                isTransparentPass = true,
                                cameraPos = reflCamPos,
                                viewProj = reflectionCulling.reflViewProjMat,
                                counters = frameCounters,
                            )
                        } finally {
                            GLES20.glDepthMask(true)
                            GLES20.glDisable(GLES20.GL_BLEND)
                            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
                            GLES20.glEnable(GLES20.GL_CULL_FACE)
                            GLES20.glCullFace(GLES20.GL_BACK)
                        }
                    }
                } finally {
                    offscreenReflectionPassActive = false
                }
                // Restore GL_CCW winding, clip uniform, viewport, and active scene FBO immediately.
                GLES20.glFrontFace(GLES20.GL_CCW)
                reflPass.endPass(
                    restoreFbo = post?.activeSceneFboId ?: 0,
                    restoreViewportX = vx,
                    restoreViewportY = vy,
                    restoreWidth = vw,
                    restoreHeight = vh,
                )
                if (es3Pipeline && uniformBuffers.isReady) {
                    uniformBuffers.uploadFrame(
                        viewProj = viewProjMat,
                        fogColor = aurora.skyFogHorizonColor,
                        waterHeight = lighting.waterHeight,
                        fogDensity = aurora.skyFogDensity,
                        fogHeightFalloff = aurora.skyFogHeightFalloff,
                        bloomStrength = aurora.bloomStrength,
                        toneMapEnabled = if (directToneMap) 1f else 0f,
                        fogInscatter = aurora.fogInscatterColor,
                        waterFogColor = lighting.fogColor,
                        waterFogDensity = lighting.fogDensity,
                        waterFogKS = lighting.fogKS,
                        camPos = viewCamPos,
                        lightCount = activeLights.size,
                        lightDir = lighting.lightDir,
                        lightColor = lighting.lightColor,
                        ambientColor = lighting.ambient,
                        lightPosRange = lightPosRangeBuf,
                        lightColorInt = lightColorIntBuf,
                        waterClipZ = GlesUniformBuffers.NO_WATER_CLIP_Z,
                    )
                }
                GLES20.glEnable(GLES20.GL_DEPTH_TEST)
                GLES20.glDepthFunc(GLES20.GL_LESS)
                GLES20.glDepthMask(true)
            }
        }

        // 0b. Optional ES 3.0 amortized local reflection probe cubemap capture (1 face/frame)
        val probePass = localProbeCapturePass
        if (probePass != null) {
            val canRunLocalProbe = GlesLocalProbeCapturePass.shouldRunLocalProbeCapture(
                isEs3 = es3Pipeline,
                fboBroken = post?.isFboBroken == true || probePass.isBroken,
                optionalPostAllowed = allowOptionalPostForViewport,
                dynamicSkyIbl = dynamicSkyIbl,
                pictureInPictureMode = pictureInPictureMode,
                stereoPreviewEnabled = stereoPreviewEnabled,
                cubemapOverrideActive = cubemapPoseOverride != null,
                isolatedLocalId = effectiveFilter.isolatedLocalId,
                deviceTier = deviceTier,
                allowLocalProbeCaptureBudget = currentBudget.allowLocalProbeCapture,
            )
            if (!canRunLocalProbe) {
                if (probePass.hasAllocatedTargets) {
                    probePass.releaseTargets()
                }
                activeLocalProbeTexId = 0
                activeLocalProbeUniforms = null
                localProbeCrossFade.reset()
            } else {
                val probeObj = enclosingLocalProbeObj
                val probeParams = probeObj?.reflectionProbe
                val probeTransform = if (probeObj != null && probeParams != null && !probeParams.isMirror) {
                    session.scene.worldTransform(probeObj)
                } else {
                    null
                }
                val probeRestoreFbo = post?.activeSceneFboId ?: 0
                val probeCaptureColorSpace = resolveGlesOffscreenReflectionCaptureColorSpace(
                    sceneLinearOutput = linearSceneOutput,
                )
                var capturedFace = false
                val readyProbeTex = probePass.stepAndRender(
                    probeLocalId = probeObj?.localId,
                    probeCenter = probeTransform?.first,
                    probe = probeParams,
                    structuralVersion = session.scene.structuralVersion,
                    cameraNear = CAMERA_NEAR,
                    cameraFar = CAMERA_FAR,
                    moderateLoad = currentBudget.tier != AdaptiveFrameGovernor.BudgetTier.FULL,
                    allowCapture = true,
                    allowDynamicRecapture = !effectiveBatterySaver,
                    wantHdrColorTarget = probeCaptureColorSpace.wantHdrColorTarget,
                    restoreFbo = probeRestoreFbo,
                    restoreViewportX = vx,
                    restoreViewportY = vy,
                    restoreWidth = vw,
                    restoreHeight = vh,
                ) { faceVp, faceSkyVp, faceCamPos ->
                    capturedFace = true
                    val probeClearRgb = resolveGlesClearColor(
                        studioBackdrop,
                        lighting.sky,
                        linearOutput = probeCaptureColorSpace.linearOutput,
                    )
                    GLES20.glClearColor(probeClearRgb[0], probeClearRgb[1], probeClearRgb[2], 1f)
                    try {
                        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
                        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
                        GLES20.glDepthFunc(GLES20.GL_LESS)
                        GLES20.glDepthMask(true)
                        GLES20.glFrontFace(GLES20.GL_CCW)
                        if (es3Pipeline && uniformBuffers.isReady) {
                            uniformBuffers.uploadFrame(
                                viewProj = faceVp,
                                fogColor = aurora.skyFogHorizonColor,
                                waterHeight = lighting.waterHeight,
                                fogDensity = aurora.skyFogDensity,
                                fogHeightFalloff = aurora.skyFogHeightFalloff,
                                bloomStrength = aurora.bloomStrength,
                                toneMapEnabled = probeCaptureColorSpace.toneMapEnabled,
                                fogInscatter = aurora.fogInscatterColor,
                                waterFogColor = lighting.fogColor,
                                waterFogDensity = lighting.fogDensity,
                                waterFogKS = lighting.fogKS,
                                camPos = faceCamPos,
                                lightCount = activeLights.size,
                                lightDir = lighting.lightDir,
                                lightColor = lighting.lightColor,
                                ambientColor = lighting.ambient,
                                lightPosRange = lightPosRangeBuf,
                                lightColorInt = lightColorIntBuf,
                                waterClipZ = GlesUniformBuffers.NO_WATER_CLIP_Z,
                            )
                        }
                        if (effectiveFilter.showSky && !studioOverride) {
                            env.drawSky(
                                lib[GlesShaderProgramId.SKY],
                                faceSkyVp,
                                shaderTimeSeconds,
                                aurora,
                                directToneMap = probeCaptureColorSpace.directToneMap,
                                allowAurora = false,
                                counters = frameCounters,
                            )
                        }
                        if (effectiveFilter.showTerrain && effectiveFilter.isolatedLocalId == null) {
                            env.drawTerrain(
                                lib[GlesShaderProgramId.TERRAIN],
                                faceVp,
                                lighting,
                                faceCamPos,
                                aurora,
                                linearOutput = probeCaptureColorSpace.linearOutput,
                                frustumCuller = null,
                                maxDrawDistance = effectiveDrawDistanceMeters(),
                                uboReady = es3Pipeline && uniformBuffers.isReady,
                                lightCount = activeLights.size,
                                lightPosRange = lightPosRangeBuf,
                                lightColorInt = lightColorIntBuf,
                                projectors = activeProjectors,
                                projectorBuffers = projectorUniformBuffers,
                                counters = frameCounters,
                                skyIbl = skyIblManager,
                                iblAmbiance = localProbeAmbiance.currentAmbiance,
                                waterClipZ = GlesUniformBuffers.NO_WATER_CLIP_Z,
                            )
                        }
                        GLES20.glDisable(GLES20.GL_BLEND)
                        GLES20.glDepthMask(true)
                        GLES20.glEnable(GLES20.GL_CULL_FACE)
                        GLES20.glCullFace(GLES20.GL_BACK)
                        val probeOpaque = reflectionCulling.filterLocalProbeOpaque(buckets.opaque)
                        val probeOpaqueBatches = GlesDrawListPlanner.resolveOpaqueInstanceBatchesForPass(
                            sourceOpaque = buckets.opaque,
                            sourceBatches = buckets.opaqueBatches,
                            filteredOpaque = probeOpaque,
                            scratch = filteredOpaqueBatchScratch,
                            instancingEnabled = instancingEnabled,
                        )
                        offscreenReflectionPassActive = true
                        try {
                            drawBucket(
                                probeOpaque,
                                lib,
                                tex,
                                env,
                                aurora,
                                probeCaptureColorSpace.directToneMap,
                                isTransparentPass = false,
                                cameraPos = faceCamPos,
                                viewProj = faceVp,
                                batches = probeOpaqueBatches,
                                counters = frameCounters,
                            )
                        } finally {
                            offscreenReflectionPassActive = false
                        }
                    } finally {
                        GLES20.glClearColor(sceneClearRgb[0], sceneClearRgb[1], sceneClearRgb[2], 1f)
                    }
                }
                if (capturedFace && es3Pipeline && uniformBuffers.isReady) {
                    uniformBuffers.uploadFrame(
                        viewProj = viewProjMat,
                        fogColor = aurora.skyFogHorizonColor,
                        waterHeight = lighting.waterHeight,
                        fogDensity = aurora.skyFogDensity,
                        fogHeightFalloff = aurora.skyFogHeightFalloff,
                        bloomStrength = aurora.bloomStrength,
                        toneMapEnabled = if (directToneMap) 1f else 0f,
                        fogInscatter = aurora.fogInscatterColor,
                        waterFogColor = lighting.fogColor,
                        waterFogDensity = lighting.fogDensity,
                        waterFogKS = lighting.fogKS,
                        camPos = viewCamPos,
                        lightCount = activeLights.size,
                        lightDir = lighting.lightDir,
                        lightColor = lighting.lightColor,
                        ambientColor = lighting.ambient,
                        lightPosRange = lightPosRangeBuf,
                        lightColorInt = lightColorIntBuf,
                        waterClipZ = GlesUniformBuffers.NO_WATER_CLIP_Z,
                    )
                }
                GLES20.glEnable(GLES20.GL_DEPTH_TEST)
                GLES20.glDepthFunc(GLES20.GL_LESS)
                GLES20.glDepthMask(true)

                val readyProbeScale = probeObj?.scale
                val hasReadyLocalProbe = isGlesLocalProbeReadyToBind(
                    readyProbeTex = readyProbeTex,
                    probeParams = probeParams,
                    hasProbeTransform = probeTransform != null && readyProbeScale != null,
                )
                val probeBinding = resolveGlesLocalProbeBinding(
                    crossFade = localProbeCrossFade,
                    dtSeconds = lastFrameDtSeconds,
                    readyProbeTex = readyProbeTex,
                    hasReadyBoxProbe = hasReadyLocalProbe,
                    previousTexId = activeLocalProbeTexId,
                    previousUniforms = activeLocalProbeUniforms,
                    isTextureCached = probePass::isCachedTexture,
                ) { fadeWeight ->
                    val params = checkNotNull(probeParams)
                    val transform = checkNotNull(probeTransform)
                    val scale = checkNotNull(readyProbeScale)
                    buildGlesLocalProbeUniforms(
                        probeParams = params,
                        center = transform.first,
                        rotation = transform.second,
                        scale = scale,
                        cubemapLevels = probePass.cubemapLevels,
                        reflectionProbeAmbiance = latestEnvSample.sky.reflectionProbeAmbiance,
                        weight = fadeWeight,
                    )
                }
                activeLocalProbeTexId = probeBinding.texId
                activeLocalProbeUniforms = probeBinding.uniforms
                probePass.destroyRetired()
            }
        }

        // 0c. Optional ES 3.0 half-resolution (<= 512 px) oblique planar mirror reflection pass
        val mirrorPass = planarMirrorPass
        if (mirrorPass != null) {
            val canRunMirror = GlesPlanarMirrorPass.shouldRenderPlanarMirror(
                isEs3 = es3Pipeline,
                fboBroken = post?.isFboBroken == true || mirrorPass.isBroken,
                optionalPostAllowed = allowOptionalPostForViewport,
                pictureInPictureMode = pictureInPictureMode,
                stereoPreviewEnabled = stereoPreviewEnabled,
                cubemapOverrideActive = cubemapPoseOverride != null,
                isolatedLocalId = effectiveFilter.isolatedLocalId,
                hasReflectionProbes = session.scene.hasReflectionProbes,
                deviceTier = deviceTier,
                allowPlanarMirrorsBudget = currentBudget.allowPlanarMirrors,
            )
            if (!canRunMirror) {
                val _ = handleGlesPlanarMirrorDisabled(
                    canRunMirror = false,
                    hasAllocatedTargets = mirrorPass.hasAllocatedTargets,
                    releaseTargets = mirrorPass::releaseTargets,
                    markSkippedThisFrame = mirrorPass::markSkippedThisFrame,
                )
            } else {
                val visibleMirror = reflectionCulling.activePlanarMirror ?: PlanarMirrorMath.findNearestVisibleMirror(
                    scene = session.scene,
                    cameraEye = pose.eye,
                    drawDistanceMeters = effectiveDrawDistanceMeters(),
                    culler = frustumCuller,
                )
                val mirrorRestoreFbo = post?.activeSceneFboId ?: 0
                val structuralVer = session.scene.structuralVersion
                val moderateLoad = currentBudget.tier != AdaptiveFrameGovernor.BudgetTier.FULL
                val mirrorCaptureColorSpace = resolveGlesOffscreenReflectionCaptureColorSpace(
                    sceneLinearOutput = linearSceneOutput,
                )
                if (visibleMirror == null) {
                    mirrorPass.markSkippedThisFrame()
                } else {
                    val shouldRedrawMirror = mirrorPass.shouldRedrawForFrame(
                        viewportWidth = vw,
                        viewportHeight = vh,
                        wantHdrColorTarget = mirrorCaptureColorSpace.wantHdrColorTarget,
                        activeMirrorLocalId = visibleMirror.localId,
                        currentPose = pose,
                        structuralVersion = structuralVer,
                        moderateLoad = moderateLoad,
                    )
                    if (!shouldRedrawMirror && mirrorPass.reuseCachedTarget(visibleMirror)) {
                        // Cached mirror FBO texture and mirrorViewProjMat rebound without redrawing.
                    } else if (
                        mirrorPass.beginPass(
                            viewportWidth = vw,
                            viewportHeight = vh,
                            wantHdrColorTarget = mirrorCaptureColorSpace.wantHdrColorTarget,
                            restoreFbo = mirrorRestoreFbo,
                        )
                    ) {
                        val _ = mirrorPass.prepareMatrices(
                            mainCameraPose = pose,
                            fovYDegrees = fov.toDouble(),
                            aspect = vpAspect.coerceAtLeast(0.1f).toDouble(),
                            mirror = visibleMirror,
                            cameraNear = CAMERA_NEAR,
                            cameraFar = CAMERA_FAR,
                        )
                        val mirrorClearRgb = resolveGlesClearColor(
                            studioBackdrop,
                            lighting.sky,
                            linearOutput = mirrorCaptureColorSpace.linearOutput,
                        )
                        GLES20.glClearColor(mirrorClearRgb[0], mirrorClearRgb[1], mirrorClearRgb[2], 1f)
                        try {
                            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
                            GLES20.glEnable(GLES20.GL_DEPTH_TEST)
                            GLES20.glDepthFunc(GLES20.GL_LESS)
                            GLES20.glDepthMask(true)
                            if (es3Pipeline && uniformBuffers.isReady) {
                                uniformBuffers.uploadFrame(
                                    viewProj = mirrorPass.mirrorViewProjMat,
                                    fogColor = aurora.skyFogHorizonColor,
                                    waterHeight = lighting.waterHeight,
                                    fogDensity = aurora.skyFogDensity,
                                    fogHeightFalloff = aurora.skyFogHeightFalloff,
                                    bloomStrength = aurora.bloomStrength,
                                    toneMapEnabled = mirrorCaptureColorSpace.toneMapEnabled,
                                    fogInscatter = aurora.fogInscatterColor,
                                    waterFogColor = lighting.fogColor,
                                    waterFogDensity = lighting.fogDensity,
                                    waterFogKS = lighting.fogKS,
                                    camPos = mirrorPass.mirrorCamPos,
                                    lightCount = activeLights.size,
                                    lightDir = lighting.lightDir,
                                    lightColor = lighting.lightColor,
                                    ambientColor = lighting.ambient,
                                    lightPosRange = lightPosRangeBuf,
                                    lightColorInt = lightColorIntBuf,
                                    waterClipZ = GlesUniformBuffers.NO_WATER_CLIP_Z,
                                )
                            }
                            GLES20.glFrontFace(GLES20.GL_CW)
                            if (effectiveFilter.showSky && !studioOverride) {
                                env.drawSky(
                                    lib[GlesShaderProgramId.SKY],
                                    mirrorPass.mirrorSkyViewProjMat,
                                    shaderTimeSeconds,
                                    aurora,
                                    directToneMap = mirrorCaptureColorSpace.directToneMap,
                                    allowAurora = false,
                                    counters = frameCounters,
                                )
                            }
                            if (effectiveFilter.showTerrain && effectiveFilter.isolatedLocalId == null) {
                                env.drawTerrain(
                                    lib[GlesShaderProgramId.TERRAIN],
                                    mirrorPass.mirrorViewProjMat,
                                    lighting,
                                    mirrorPass.mirrorCamPos,
                                    aurora,
                                    linearOutput = mirrorCaptureColorSpace.linearOutput,
                                    frustumCuller = reflectionCulling.planarMirrorFrustumCuller,
                                    maxDrawDistance = effectiveDrawDistanceMeters(),
                                    uboReady = es3Pipeline && uniformBuffers.isReady,
                                    lightCount = activeLights.size,
                                    lightPosRange = lightPosRangeBuf,
                                    lightColorInt = lightColorIntBuf,
                                    projectors = activeProjectors,
                                    projectorBuffers = projectorUniformBuffers,
                                    counters = frameCounters,
                                    skyIbl = skyIblManager,
                                    iblAmbiance = localProbeAmbiance.currentAmbiance,
                                    waterClipZ = GlesUniformBuffers.NO_WATER_CLIP_Z,
                                )
                            }
                            GLES20.glDisable(GLES20.GL_BLEND)
                            GLES20.glDepthMask(true)
                            GLES20.glEnable(GLES20.GL_CULL_FACE)
                            GLES20.glCullFace(GLES20.GL_BACK)
                            val mirrorOpaque = reflectionCulling.filterPlanarMirrorOpaque(buckets.opaque)
                            val mirrorOpaqueBatches = GlesDrawListPlanner.resolveOpaqueInstanceBatchesForPass(
                                sourceOpaque = buckets.opaque,
                                sourceBatches = buckets.opaqueBatches,
                                filteredOpaque = mirrorOpaque,
                                scratch = filteredOpaqueBatchScratch,
                                instancingEnabled = instancingEnabled,
                            )
                            offscreenReflectionPassActive = true
                            try {
                                drawBucket(
                                    mirrorOpaque,
                                    lib,
                                    tex,
                                    env,
                                    aurora,
                                    mirrorCaptureColorSpace.directToneMap,
                                    isTransparentPass = false,
                                    cameraPos = mirrorPass.mirrorCamPos,
                                    viewProj = mirrorPass.mirrorViewProjMat,
                                    batches = mirrorOpaqueBatches,
                                    counters = frameCounters,
                                )
                            } finally {
                                offscreenReflectionPassActive = false
                            }
                            GLES20.glFrontFace(GLES20.GL_CCW)
                            mirrorPass.endPass(
                                activeMirror = visibleMirror,
                                restoreFbo = mirrorRestoreFbo,
                                restoreViewportX = vx,
                                restoreViewportY = vy,
                                restoreWidth = vw,
                                restoreHeight = vh,
                                cameraPose = pose,
                                structuralVersion = structuralVer,
                            )
                        } finally {
                            GLES20.glClearColor(sceneClearRgb[0], sceneClearRgb[1], sceneClearRgb[2], 1f)
                        }
                        if (es3Pipeline && uniformBuffers.isReady) {
                            uniformBuffers.uploadFrame(
                                viewProj = viewProjMat,
                                fogColor = aurora.skyFogHorizonColor,
                                waterHeight = lighting.waterHeight,
                                fogDensity = aurora.skyFogDensity,
                                fogHeightFalloff = aurora.skyFogHeightFalloff,
                                bloomStrength = aurora.bloomStrength,
                                toneMapEnabled = if (directToneMap) 1f else 0f,
                                fogInscatter = aurora.fogInscatterColor,
                                waterFogColor = lighting.fogColor,
                                waterFogDensity = lighting.fogDensity,
                                waterFogKS = lighting.fogKS,
                                camPos = viewCamPos,
                                lightCount = activeLights.size,
                                lightDir = lighting.lightDir,
                                lightColor = lighting.lightColor,
                                ambientColor = lighting.ambient,
                                lightPosRange = lightPosRangeBuf,
                                lightColorInt = lightColorIntBuf,
                                waterClipZ = GlesUniformBuffers.NO_WATER_CLIP_Z,
                            )
                        }
                        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
                        GLES20.glDepthFunc(GLES20.GL_LESS)
                        GLES20.glDepthMask(true)
                    } else {
                        mirrorPass.markSkippedThisFrame()
                    }
                }
            }
        }

        // 1. Sky dome + night sky aurora (rotation-only view matrix)
        if (effectiveFilter.showSky && !studioOverride) {
            viewMat.copyInto(skyViewMat, destinationOffset = 0, startIndex = 0, endIndex = 16)
            skyViewMat[12] = 0f
            skyViewMat[13] = 0f
            skyViewMat[14] = 0f
            Matrix.multiplyMM(skyViewProjMat, 0, projMat, 0, skyViewMat, 0)
            env.drawSky(
                lib[GlesShaderProgramId.SKY],
                skyViewProjMat,
                shaderTimeSeconds,
                aurora,
                directToneMap = directToneMap,
                allowAurora =
                softwareRendererCaps.allowOffscreenPostProcessing &&
                    isGlesOptionalPostAllowed(
                        batterySaverEnabled = effectiveBatterySaver,
                        deviceTier = deviceTier,
                        allowOptionalPostFx = currentBudget.allowOptionalPostFx,
                        gpuOverloaded = framePacing.isGpuOverloaded,
                        thermalThrottling = isThermalThrottling,
                    ) &&
                    !pictureInPictureMode,
                counters = frameCounters,
            )
        }

        // 2 & 3. Opaque terrain + prims/meshes/avatars (write ES 3.0 MRT material mask when SSR is active)
        post?.beginOpaqueMaterialMaskPass()
        try {
            // 2. Terrain heightmap
            if (effectiveFilter.showTerrain && effectiveFilter.isolatedLocalId == null) {
                val activeTerrainCuller = if (cubemapPoseOverride != null) null else frustumCuller
                val activeTerrainDrawDistance =
                    if (cubemapPoseOverride != null) Float.POSITIVE_INFINITY else effectiveDrawDistanceMeters()
                env.drawTerrain(
                    lib[GlesShaderProgramId.TERRAIN],
                    viewProjMat,
                    lighting,
                    viewCamPos,
                    aurora,
                    linearOutput = linearSceneOutput,
                    frustumCuller = activeTerrainCuller,
                    maxDrawDistance = activeTerrainDrawDistance,
                    uboReady = es3Pipeline && uniformBuffers.isReady,
                    lightCount = activeLights.size,
                    lightPosRange = lightPosRangeBuf,
                    lightColorInt = lightColorIntBuf,
                    projectors = activeProjectors,
                    projectorBuffers = projectorUniformBuffers,
                    counters = frameCounters,
                    skyIbl = skyIblManager,
                    iblAmbiance = localProbeAmbiance.currentAmbiance,
                )
            }

            // 3. Opaque prims, meshes, sculpts, avatars, attachments
            if (pendingWireframeBufferEvict && !effectiveFilter.showWireframe) {
                pendingWireframeBufferEvict = false
                for (buf in collectActiveMeshBuffers()) {
                    buf.destroyWireframeBuffers()
                }
            }
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glDepthMask(true)
            GLES20.glEnable(GLES20.GL_CULL_FACE)
            GLES20.glCullFace(GLES20.GL_BACK)
            val mainOpaque = reflectionCulling.filterMainOpaque(buckets.opaque)
            val mainOpaqueBatches = GlesDrawListPlanner.resolveOpaqueInstanceBatchesForPass(
                sourceOpaque = buckets.opaque,
                sourceBatches = buckets.opaqueBatches,
                filteredOpaque = mainOpaque,
                scratch = filteredOpaqueBatchScratch,
                instancingEnabled = instancingEnabled,
            )
            drawBucket(
                mainOpaque,
                lib,
                tex,
                env,
                aurora,
                directToneMap,
                isTransparentPass = false,
                cameraPos = viewCamPos,
                batches = mainOpaqueBatches,
                counters = frameCounters,
                wireframe = effectiveFilter.showWireframe && cubemapPoseOverride == null,
            )
        } finally {
            post?.endOpaqueMaterialMaskPass()
        }

        // 4. Water surface & marked water prims
        var waterDepthCapturedInPass = false
        if (effectiveFilter.showWater && effectiveFilter.isolatedLocalId == null) {
            val refractCaptured =
                if (post?.isWaterRefractionReady == true) {
                    post.capturePreWaterSnapshot(vx, vy, vw, vh)
                } else {
                    false
                }
            if (refractCaptured) {
                refractionCapturedThisFrame = true
                if ((post?.waterRefractionDepthTexId ?: 0) != 0) {
                    waterDepthCapturedInPass = true
                }
            }
            val activeWaterCuller = if (cubemapPoseOverride != null) null else frustumCuller
            env.drawWater(
                lib[GlesShaderProgramId.WATER],
                viewProjMat,
                lighting.waterHeight,
                shaderTimeSeconds,
                lighting,
                viewCamPos,
                waterPrimRenderer.activePrims,
                linearOutput = linearSceneOutput,
                frustumCuller = activeWaterCuller,
                viewMatrix = viewMat,
                viewportWidth = vw,
                viewportHeight = vh,
                cameraNear = CAMERA_NEAR,
                cameraFar = CAMERA_FAR,
                refractColorTexId = if (refractCaptured) post?.waterRefractionColorTexId ?: 0 else 0,
                refractDepthTexId = if (refractCaptured) post?.waterRefractionDepthTexId ?: 0 else 0,
                planarReflectionTexId = if (canRunPlanarReflection) waterReflectionPass?.reflectionTextureId ?: 0 else 0,
                planarReflectionMatrix = if (canRunPlanarReflection) reflectionCulling.reflViewProjMat else null,
                planarReflectionMaxLod = if (canRunPlanarReflection) waterReflectionPass?.maxLod ?: 0f else 0f,
                regionDisplacers = waterPrimRenderer.regionDisplacerCuts(lighting.waterHeight),
                counters = frameCounters,
            )
            waterPrimRenderer.collectWallDrawItems(
                tex.whiteTextureId,
                viewCamPos,
                scratchWaterWallItems,
                frustumCuller = activeWaterCuller,
            )
            if (scratchWaterWallItems.isNotEmpty()) {
                GLES20.glEnable(GLES20.GL_BLEND)
                GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
                GLES20.glDepthMask(false)
                GLES20.glEnable(GLES20.GL_CULL_FACE)
                GLES20.glCullFace(GLES20.GL_BACK)
                drawBucket(
                    scratchWaterWallItems,
                    lib,
                    tex,
                    env,
                    aurora,
                    directToneMap,
                    isTransparentPass = true,
                    cameraPos = viewCamPos,
                    counters = frameCounters,
                )
                GLES20.glDepthMask(true)
                GLES20.glDisable(GLES20.GL_BLEND)
                GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            }
        }

        // 5. Transparent faces (back-to-front)
        val mainTransparentItems = reflectionCulling.filterMainTransparent(buckets.transparent)
        if (mainTransparentItems.isNotEmpty()) {
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            GLES20.glDepthMask(false)
            GLES20.glEnable(GLES20.GL_CULL_FACE)
            GLES20.glCullFace(GLES20.GL_BACK)
            drawBucket(
                mainTransparentItems,
                lib,
                tex,
                env,
                aurora,
                directToneMap,
                isTransparentPass = true,
                cameraPos = viewCamPos,
                counters = frameCounters,
                wireframe = effectiveFilter.showWireframe && cubemapPoseOverride == null,
            )
            GLES20.glDepthMask(true)
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        }

        // 5b. 3D terrain-draped parcel overlays (property lines, land ownership tints, 40m ban lines)
        val effectivePropertyLines = showPropertyLines || effectiveFilter.showPropertyLines
        val effectiveLandOwners = showLandOwners || effectiveFilter.showLandOwners
        val effectiveBanMode = if (banLineMode != BanLineMode.HIDE) banLineMode else effectiveFilter.banLineMode
        parcelOverlayRenderer.syncAndDraw(
            program = lib[GlesShaderProgramId.PARTICLE],
            viewProj = viewProjMat,
            whiteTextureId = tex.whiteTextureId,
            overlay = session.parcelOverlayState,
            heightmap = session.heightmap,
            showPropertyLines = effectivePropertyLines,
            showLandOwners = effectiveLandOwners,
            banLineMode = effectiveBanMode,
            avatarPos = session.agentPosition.value,
            linearOutput = linearSceneOutput,
            counters = frameCounters,
        )

        // 5c. On-demand Physics Shapes collision debug overlay (GL_TRIANGLES fill + GL_LINES outline)
        if (cubemapPoseOverride == null) {
            physicsOverlayRenderer.syncAndDraw(
                program = lib[GlesShaderProgramId.PRIM_UNLIT],
                viewProj = viewProjMat,
                whiteTextureId = tex.whiteTextureId,
                filter = effectiveFilter,
                cameraPos = Vec3(viewCamPos[0], viewCamPos[1], viewCamPos[2]),
                maxDrawDistanceMeters = effectiveDrawDistanceMeters(),
                isEs3 = es3Pipeline,
                directToneMap = directToneMap,
                counters = frameCounters,
            )
        }

        // 6. Particles & 3D sky beacons
        val effectsBudget = resolveEffectsBudget()
        val activeBeaconCuller = if (cubemapPoseOverride != null) null else frustumCuller
        if (particleBatches.isNotEmpty || activeBeacon != null || categoryBeacons.isNotEmpty()) {
            val allowParticleSoftDepth =
                shouldUseGlesParticleSoftDepthFade(
                    isEs3 = es3Pipeline,
                    fboBroken = post?.isFboBroken == true,
                    depthTexUnsupported = post?.isDepthTexUnsupported == true,
                    allowOffscreenPostProcessing = softwareRendererCaps.allowOffscreenPostProcessing,
                    pictureInPictureMode = pictureInPictureMode,
                    hasActiveParticles = particleBatches.isNotEmpty,
                    deviceTier = deviceTier,
                    batterySaverEnabled = effectiveBatterySaver,
                    conserveBudget = currentBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                    allowOptionalPostFx = currentBudget.allowOptionalPostFx,
                    gpuOverloaded = framePacing.isGpuOverloaded,
                    thermalThrottling = appliedThermalTier != ThermalHeadroomTier.NORMAL,
                )
            val candidateDepthTexId = post?.waterRefractionDepthTexId ?: 0
            val particleDepthPlan =
                resolveGlesParticleDepthPlan(
                    isEs3 = es3Pipeline,
                    allowSoftDepthFade = allowParticleSoftDepth,
                    hasActiveParticles = particleBatches.isNotEmpty,
                    waterDepthCapturedThisFrame = waterDepthCapturedInPass,
                    refractDepthTexReady = candidateDepthTexId != 0,
                )
            val particleDepthTexId =
                when {
                    !particleDepthPlan.enabled -> 0

                    particleDepthPlan.shouldBlitDepthOnly -> {
                        if (post?.captureSceneDepthSnapshot(vx, vy, vw, vh) == true) {
                            post.waterRefractionDepthTexId
                        } else {
                            0
                        }
                    }

                    else -> candidateDepthTexId
                }
            val rx = viewMat[0]
            val ry = viewMat[4]
            val rz = viewMat[8]
            val ux = viewMat[1]
            val uy = viewMat[5]
            val uz = viewMat[9]
            env.drawParticlesAndBeacon(
                program = lib[GlesShaderProgramId.PARTICLE],
                viewProj = viewProjMat,
                particleBatches = particleBatches,
                beacon = activeBeacon,
                rx = rx,
                ry = ry,
                rz = rz,
                ux = ux,
                uy = uy,
                uz = uz,
                maxSpritesTotal = effectsBudget.maxParticles,
                linearOutput = linearSceneOutput,
                categoryBeacons = categoryBeacons,
                beaconHalfWidth = effectiveFilter.beaconWidthMeters,
                frustumCuller = activeBeaconCuller,
                cameraPos = viewCamPos,
                lighting = lighting,
                bloomStrength = aurora.bloomStrength,
                counters = frameCounters,
                aurora = aurora,
                viewportWidth = vw,
                viewportHeight = vh,
                cameraNear = CAMERA_NEAR,
                cameraFar = CAMERA_FAR,
                sceneDepthTexId = particleDepthTexId,
                softFadeDistance = app.linkpoint.viewer.world.ParticleBatch.DEFAULT_SOFT_FADE_DISTANCE_METERS,
            )
        }

        // 7. World-space dynamic weather precipitation (rain, snow, sleet)
        val weatherFrame = latestWeatherFrame
        if (
            effectiveFilter.showSky &&
            !studioOverride &&
            effectsBudget.allowWeather &&
            weatherFrame.isPrecipitationVisible &&
            softwareRendererCaps.allowOffscreenPostProcessing &&
            isGlesOptionalPostAllowed(
                batterySaverEnabled = effectiveBatterySaver,
                deviceTier = deviceTier,
                allowOptionalPostFx = currentBudget.allowOptionalPostFx,
                gpuOverloaded = framePacing.isGpuOverloaded,
                thermalThrottling = isThermalThrottling,
            )
        ) {
            env.drawWeatherPrecip(
                program = lib[GlesShaderProgramId.WEATHER_PRECIP],
                viewProj = viewProjMat,
                frame = weatherFrame,
                cameraPos = viewCamPos,
                timeSeconds = shaderTimeSeconds,
                maxDropCount = effectsBudget.maxWeatherDrops,
                linearOutput = linearSceneOutput,
                counters = frameCounters,
            )
        }

        // 8. Sun & Moon crepuscular god rays (additive screen-space scattering)
        if (softwareRendererCaps.allowOffscreenPostProcessing &&
            shouldDrawGlesGodRays(
                allowScreenSpaceOverlays = allowScreenSpaceOverlays,
                showSky = effectiveFilter.showSky,
                studioOverride = studioOverride,
                showGodRays = effectiveFilter.showGodRays,
                isolatedLocalId = effectiveFilter.isolatedLocalId,
                godRaysStrength = aurora.godRaysStrength,
                batterySaverEnabled = effectiveBatterySaver,
                deviceTier = deviceTier,
                allowOptionalPostFx = currentBudget.allowOptionalPostFx,
                gpuOverloaded = framePacing.isGpuOverloaded,
                thermalThrottling = isThermalThrottling,
            )
        ) {
            val drewGodRays = post?.drawGodRays(
                lib[GlesShaderProgramId.GOD_RAYS],
                aurora,
                shaderTimeSeconds,
                vpAspect,
                linearOutput = linearSceneOutput,
                counters = frameCounters,
            ) == true
            if (drewGodRays) {
                godRaysExecutedThisFrame = true
            }
        }
    }

    private fun collectOwnedRiggedAttachments(
        avatarLocalId: Long,
        outIds: MutableCollection<Long>,
    ) {
        for (candidateId in dynamicDrawnIndex.animatedDrawnIds) {
            val candidate = drawn[candidateId] ?: continue
            if (candidate.isRiggedAttachment && candidate.ownerAvatarLocalId == avatarLocalId) {
                val _ = outIds.add(candidateId)
            }
        }
    }

    /**
     * Advances [avatarRevealCoordinator] for tracked avatars currently in [AvatarLoadPhase.LOADING]
     * or [AvatarLoadPhase.REVEALING] without scanning non-avatar objects.
     *
     * Live pulse and vertical reveal-height uniforms are read directly from
     * [SharedAvatarRevealCoordinator.snapshotFor] during drawing; only an actual
     * [AvatarLoadPhase] transition queues the avatar and its owned rigged attachments for a
     * targeted draw-cache patch.
     */
    private fun stepAvatarReveals(
        tex: GlesTextureCache,
        outAffectedIds: MutableSet<Long>,
    ) {
        avatarRevealCoordinator.copyLoadingOrRevealingAvatarIds(scratchRevealAvatarIds)
        if (scratchRevealAvatarIds.isEmpty()) return

        val nowMs = System.currentTimeMillis()
        val mode = auroraSettings.avatarLoadingSilhouetteMode
        val batterySaver = effectiveBatterySaver
        val governorTier = currentBudget.tier

        for (idx in scratchRevealAvatarIds.indices) {
            val avatarId = scratchRevealAvatarIds[idx]
            val d = drawn[avatarId]
            val o = session.scene.get(avatarId)
            if (d == null || o == null || !o.isAvatar) {
                avatarRevealCoordinator.remove(avatarId)
                continue
            }
            val prevPhase = avatarRevealCoordinator.snapshotFor(avatarId).phase
            val isJelly = d.appliedJellyDoll
            var anyPendingBodyTex = false
            if (prevPhase == AvatarLoadPhase.LOADING && !isJelly) {
                for (i in d.faces.indices) {
                    if (d.appliedHidden[i]) continue
                    val texId = d.appliedTextureIds[i] ?: continue
                    if (tex.peekResident(texId, colorSpace = TextureColorSpace.SRGB) == null) {
                        anyPendingBodyTex = true
                        break
                    }
                }
            }
            val nextSnap = avatarRevealCoordinator.updateAvatar(
                avatarLocalId = avatarId,
                nowMs = nowMs,
                worldPosZ = d.worldCenterPos.z,
                avatarScaleZ = o.scale.z,
                hasPendingBodyTextures = anyPendingBodyTex,
                hasPendingRiggedAttachments = avatarId in pendingRiggedAttachmentOwners,
                isJellyDolled = isJelly,
                mode = mode,
                batterySaverEnabled = batterySaver,
                governorTier = governorTier,
            )
            if (nextSnap.phase != prevPhase) {
                val _ = outAffectedIds.add(avatarId)
                if (prevPhase == AvatarLoadPhase.LOADING || nextSnap.phase == AvatarLoadPhase.LOADING) {
                    collectOwnedRiggedAttachments(avatarId, outAffectedIds)
                }
            }
        }
    }

    private inline fun rebuildAffectedObjects(
        tex: GlesTextureCache,
        affectedIds: Set<Long>,
        abortWhenCacheDirty: Boolean,
        commit: (Long, List<GlesDrawItem<GlesMeshBuffer>>) -> Unit,
    ) {
        val fogEye = lastCameraPose.eye
        val budget = currentBudget
        val tierPolicy = RenderTierPolicy.forTier(deviceTier)
        val discardBoost = budget.distantDiscardBoost
        val maxDim = textureFetcher.maxDimension
        val highlightTransparent = renderDebugFilter.highlightTransparent

        var extraAttachments: ArrayList<Long>? = null
        isRebuildingObjectDrawItems = true
        try {
            for (localId in affectedIds) {
                val d = drawn[localId]
                val o = session.scene.get(localId)
                if (d == null || o == null) {
                    pendingTextureIndex.clearObject(localId)
                    commit(localId, emptyList())
                    continue
                }
                val prevAvatarPhase = if (o.isAvatar) avatarRevealCoordinator.snapshotFor(localId).phase else null
                scratchObjectDrawItems.clear()
                val _ = buildDrawItemsForObject(
                    tex = tex,
                    localId = localId,
                    d = d,
                    o = o,
                    fogEye = fogEye,
                    budget = budget,
                    tierPolicy = tierPolicy,
                    discardBoost = discardBoost,
                    maxDim = maxDim,
                    highlightTransparent = highlightTransparent,
                    outItems = scratchObjectDrawItems,
                )
                if (abortWhenCacheDirty && retainedDrawCache.isDirty) return
                commit(localId, scratchObjectDrawItems)
                if (prevAvatarPhase == AvatarLoadPhase.LOADING &&
                    avatarRevealCoordinator.snapshotFor(localId).phase != AvatarLoadPhase.LOADING
                ) {
                    val list = extraAttachments ?: ArrayList<Long>().also { extraAttachments = it }
                    collectOwnedRiggedAttachments(localId, list)
                }
            }
            extraAttachments?.let { attachments ->
                for (i in attachments.indices) {
                    val attId = attachments[i]
                    if (attId in affectedIds) continue
                    val d = drawn[attId] ?: continue
                    val o = session.scene.get(attId) ?: continue
                    scratchObjectDrawItems.clear()
                    val _ = buildDrawItemsForObject(
                        tex = tex,
                        localId = attId,
                        d = d,
                        o = o,
                        fogEye = fogEye,
                        budget = budget,
                        tierPolicy = tierPolicy,
                        discardBoost = discardBoost,
                        maxDim = maxDim,
                        highlightTransparent = highlightTransparent,
                        outItems = scratchObjectDrawItems,
                    )
                    if (abortWhenCacheDirty && retainedDrawCache.isDirty) return
                    commit(attId, scratchObjectDrawItems)
                }
            }
        } finally {
            isRebuildingObjectDrawItems = false
            scratchObjectDrawItems.clear()
        }
    }

    private fun appendAvatarDrawItems(
        tex: GlesTextureCache,
        localId: Long,
        d: GlesDrawnObject,
        o: SimObject,
        fogEye: Vec3,
        isJelly: Boolean,
        avatarAppState: AvatarAppearanceState?,
        distSq: Float,
        radMeters: Float,
        targetDim: Int,
        prioTier: Int,
        governorTier: app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor.BudgetTier,
        outItems: MutableList<GlesDrawItem<GlesMeshBuffer>>,
    ): Boolean {
        var anyPending = false
        val faceCount = d.faces.size
        val faceTextures = arrayOfNulls<GlesTexture>(faceCount)
        val faceTexIds = arrayOfNulls<UUID>(faceCount)
        val faceHidden = BooleanArray(faceCount)
        var anyPendingBodyTex = false

        val selfBomOverride: ((Int) -> UUID?)? = if (d.isSelfAvatar) session.localTextures::resolveBomOverride else null
        for (i in d.faces.indices) {
            val buf = d.faces[i]
            val bakedSlot =
                AvatarBodyMesh.FACE_TO_BAKED_SLOT.getOrElse(
                    buf.faceIndex,
                ) { AvatarTextureSlots.UPPER_BAKED }
            val mouselookHeadHidden = renderDebugFilter.shouldHideClassicAvatarSlotInMouselook(
                isSelfAvatar = d.isSelfAvatar,
                bakedSlot = bakedSlot,
                isMouselook = cameraRig.mode == CameraMode.MOUSELOOK,
            )
            val bomHidden = !isJelly && (avatarTracker.isClassicSlotHidden(localId, bakedSlot) || mouselookHeadHidden)
            val rawBakedId = AvatarAppearanceResolver.bakedTextureFor(bakedSlot, avatarAppState, o.textures, selfBomOverride)
            val resolved = AvatarAppearanceResolver.resolveTexture(rawBakedId, avatarAppState, o.textures, selfBomOverride)
            val effectiveTexId = if (isJelly || bomHidden || resolved.isInvisible) null else resolved.textureId
            d.appliedIsBom[i] = resolved.isBom
            touchIfUnbound(tex, d.appliedTextureIds[i], effectiveTexId)
            d.appliedTextureIds[i] = effectiveTexId
            touchIfUnbound(tex, d.appliedNormalIds[i], null)
            touchIfUnbound(tex, d.appliedMrIds[i], null)
            touchIfUnbound(tex, d.appliedEmissiveIds[i], null)
            d.appliedNormalIds[i] = null
            d.appliedMrIds[i] = null
            d.appliedEmissiveIds[i] = null
            val highPrioTex = auroraSettings.progressiveAvatarStreaming
            val glesTex =
                effectiveTexId?.let { texId ->
                    val res = tex.get(
                        id = texId,
                        highPriority = highPrioTex,
                        targetMaxDimension = targetDim,
                        colorSpace = TextureColorSpace.SRGB,
                    )
                    if (res == null || res.isPreviewMip) {
                        tex.enqueuePriority(
                            id = texId,
                            priorityTier = prioTier,
                            distanceSq = distSq,
                            targetMaxDimension = targetDim,
                            highPriority = highPrioTex,
                            colorSpace = TextureColorSpace.SRGB,
                        )
                        pendingTextureIndex.record(texId, localId)
                        anyPending = true
                    }
                    res
                }
            val hidden = !isJelly && (bomHidden || resolved.isInvisible || glesTex?.isFullyTransparent == true)
            d.appliedHidden[i] = hidden
            d.appliedFaceAlpha[i] = if (hidden) 0f else 1f
            faceTextures[i] = glesTex
            faceTexIds[i] = effectiveTexId
            faceHidden[i] = hidden
            if (!hidden && !isJelly && effectiveTexId != null && glesTex == null) {
                anyPendingBodyTex = true
            }
        }

        val revealSnap = avatarRevealCoordinator.updateAvatar(
            avatarLocalId = localId,
            nowMs = System.currentTimeMillis(),
            worldPosZ = d.worldCenterPos.z,
            avatarScaleZ = o.scale.z,
            hasPendingBodyTextures = anyPendingBodyTex,
            hasPendingRiggedAttachments = localId in pendingRiggedAttachmentOwners,
            isJellyDolled = isJelly,
            mode = auroraSettings.avatarLoadingSilhouetteMode,
            batterySaverEnabled = effectiveBatterySaver,
            governorTier = governorTier,
        )

        val dynamicSortCenter = if (d.hasLocalPosedCenter) d.localPosedCenter else null

        if (revealSnap.phase == AvatarLoadPhase.LOADING) {
            d.hasTransparentFace = true
            for (i in d.faces.indices) {
                if (faceHidden[i]) continue
                val buf = d.faces[i]
                val faceBones = d.faceBoneScratch?.getOrNull(i) ?: d.boneScratch
                val faceBoneCount = d.faceBoneCounts?.getOrNull(i) ?: d.boneCount
                val canDrawRigged = d.isGpuSkinned && buf.isRigged && faceBones != null && faceBoneCount > 0
                val localSortCenterX = if (dynamicSortCenter == null) buf.boundsCenter.x else 0f
                val localSortCenterY = if (dynamicSortCenter == null) buf.boundsCenter.y else 0f
                val localSortCenterZ = if (dynamicSortCenter == null) buf.boundsCenter.z else 0f
                val itemDistSq =
                    computeGlesDrawItemDistSq(
                        modelMatrix = d.tx,
                        camX = fogEye.x,
                        camY = fogEye.y,
                        camZ = fogEye.z,
                        localSortCenterX = localSortCenterX,
                        localSortCenterY = localSortCenterY,
                        localSortCenterZ = localSortCenterZ,
                        dynamicLocalSortCenter = dynamicSortCenter,
                    )
                d.appliedShaderPath[i] = GlesShaderProgramId.AVATAR_SILHOUETTE.programName
                outItems +=
                    GlesDrawItem(
                        localId = localId,
                        mesh = buf,
                        modelMatrix = d.tx,
                        textureGlId = tex.whiteTextureId,
                        colorR = AvatarSilhouetteBindingLogic.DEFAULT_SILHOUETTE_R,
                        colorG = AvatarSilhouetteBindingLogic.DEFAULT_SILHOUETTE_G,
                        colorB = AvatarSilhouetteBindingLogic.DEFAULT_SILHOUETTE_B,
                        colorA = AvatarSilhouetteBindingLogic.DEFAULT_SILHOUETTE_A,
                        isTransparent = true,
                        isRigged = canDrawRigged,
                        boneMatrices = if (canDrawRigged) faceBones else null,
                        boneCount = if (canDrawRigged) faceBoneCount else 0,
                        distSq = itemDistSq,
                        skeletonGroupKey = if (canDrawRigged) localId else 0L,
                        worldBoundingRadius = radMeters,
                        isSilhouette = true,
                        silhouetteRevealHeight = SharedAvatarRevealCoordinator.NO_CLIP_REVEAL_Z,
                        silhouetteLightweight = revealSnap.useLightweightFallback,
                        silhouettePulsePhase = revealSnap.pulsePhase,
                        silhouetteNormalOffset = 0f,
                        diffuseTextureId = faceTexIds[i],
                        localSortCenterX = localSortCenterX,
                        localSortCenterY = localSortCenterY,
                        localSortCenterZ = localSortCenterZ,
                        dynamicLocalSortCenter = dynamicSortCenter,
                    )
            }
            return true
        }

        if (revealSnap.phase == AvatarLoadPhase.REVEALING) {
            anyPending = true
            d.hasTransparentFace = true
        }

        for (i in d.faces.indices) {
            if (faceHidden[i]) continue
            val buf = d.faces[i]
            val glesTex = faceTextures[i]
            val useAlphaMask = !isJelly && glesTex != null && glesTex.hasAlpha && !glesTex.isFullyTransparent
            val alphaCutoff = if (useAlphaMask) 0.5f else 0f
            val (r, g, b) =
                when {
                    isJelly -> Triple(0.55f, 0.62f, 0.72f)
                    glesTex != null -> Triple(1f, 1f, 1f)
                    else -> Triple(0.84f, 0.70f, 0.60f)
                }
            val faceBones = d.faceBoneScratch?.getOrNull(i) ?: d.boneScratch
            val faceBoneCount = d.faceBoneCounts?.getOrNull(i) ?: d.boneCount
            val canDrawRigged = d.isGpuSkinned && buf.isRigged && faceBones != null && faceBoneCount > 0
            val shadowRadius =
                if (canDrawRigged) radMeters else radMeters + GLES_RIGGED_SHADOW_RADIUS_PADDING_METERS
            val localSortCenterX = if (dynamicSortCenter == null) buf.boundsCenter.x else 0f
            val localSortCenterY = if (dynamicSortCenter == null) buf.boundsCenter.y else 0f
            val localSortCenterZ = if (dynamicSortCenter == null) buf.boundsCenter.z else 0f
            val itemDistSq =
                computeGlesDrawItemDistSq(
                    modelMatrix = d.tx,
                    camX = fogEye.x,
                    camY = fogEye.y,
                    camZ = fogEye.z,
                    localSortCenterX = localSortCenterX,
                    localSortCenterY = localSortCenterY,
                    localSortCenterZ = localSortCenterZ,
                    dynamicLocalSortCenter = dynamicSortCenter,
                )
            d.appliedShaderPath[i] = if (canDrawRigged) "gles_rigged_mesh" else "gles_prim_lit"
            outItems +=
                GlesDrawItem(
                    localId = localId,
                    mesh = buf,
                    modelMatrix = d.tx,
                    textureGlId = glesTex?.glId ?: tex.whiteTextureId,
                    colorR = r,
                    colorG = g,
                    colorB = b,
                    colorA = 1f,
                    repeatU = 1f,
                    repeatV = 1f,
                    offsetU = 0f,
                    offsetV = 0f,
                    cosRot = 1f,
                    sinRot = 0f,
                    alphaCutoff = alphaCutoff,
                    glow = 0f,
                    fullbright = false,
                    isTransparent = false,
                    isRigged = canDrawRigged,
                    boneMatrices = if (canDrawRigged) faceBones else null,
                    boneCount = if (canDrawRigged) faceBoneCount else 0,
                    distSq = itemDistSq,
                    skeletonGroupKey = if (canDrawRigged) localId else 0L,
                    avatarSkinSubsurface = !isJelly && isClassicAvatarSkinFace(buf.faceIndex),
                    textureFlipY = glesTex?.isTopDown == true,
                    textureIsSrgb = glesTex?.isSrgb == true,
                    worldBoundingRadius = shadowRadius,
                    diffuseTextureId = faceTexIds[i],
                    diffuseAlphaPolicy = if (!isJelly) GlesDiffuseAlphaPolicy.AVATAR_MASK_ON_ALPHA else GlesDiffuseAlphaPolicy.FIXED,
                    usesAvatarPlaceholderTint = !isJelly && glesTex == null,
                    localSortCenterX = localSortCenterX,
                    localSortCenterY = localSortCenterY,
                    localSortCenterZ = localSortCenterZ,
                    dynamicLocalSortCenter = dynamicSortCenter,
                )
            if (revealSnap.phase == AvatarLoadPhase.REVEALING) {
                outItems +=
                    GlesDrawItem(
                        localId = localId,
                        mesh = buf,
                        modelMatrix = d.tx,
                        textureGlId = tex.whiteTextureId,
                        colorR = AvatarSilhouetteBindingLogic.DEFAULT_SILHOUETTE_R,
                        colorG = AvatarSilhouetteBindingLogic.DEFAULT_SILHOUETTE_G,
                        colorB = AvatarSilhouetteBindingLogic.DEFAULT_SILHOUETTE_B,
                        colorA = AvatarSilhouetteBindingLogic.DEFAULT_SILHOUETTE_A,
                        isTransparent = true,
                        isRigged = canDrawRigged,
                        boneMatrices = if (canDrawRigged) faceBones else null,
                        boneCount = if (canDrawRigged) faceBoneCount else 0,
                        distSq = itemDistSq,
                        skeletonGroupKey = if (canDrawRigged) localId else 0L,
                        worldBoundingRadius = radMeters,
                        isSilhouette = true,
                        silhouetteRevealHeight = revealSnap.revealWorldZ,
                        silhouetteLightweight = false,
                        silhouettePulsePhase = revealSnap.pulsePhase,
                        silhouetteNormalOffset = SharedAvatarRevealCoordinator.REVEAL_NORMAL_OFFSET_M,
                        localSortCenterX = localSortCenterX,
                        localSortCenterY = localSortCenterY,
                        localSortCenterZ = localSortCenterZ,
                        dynamicLocalSortCenter = dynamicSortCenter,
                    )
            }
        }
        return anyPending
    }

    private fun buildDrawItems(tex: GlesTextureCache): Boolean {
        scratchDrawItems.clear()
        pendingTextureIndex.clear()
        hasPendingMaterialsInBuild = false
        val fogEye = lastCameraPose.eye
        val budget = currentBudget
        val tierPolicy = RenderTierPolicy.forTier(deviceTier)
        val discardBoost = budget.distantDiscardBoost
        val maxDim = textureFetcher.maxDimension
        val highlightTransparent = renderDebugFilter.highlightTransparent
        var anyPendingTextures = false
        for ((localId, d) in drawn.entries) {
            val o = session.scene.get(localId) ?: continue
            if (buildDrawItemsForObject(
                    tex = tex,
                    localId = localId,
                    d = d,
                    o = o,
                    fogEye = fogEye,
                    budget = budget,
                    tierPolicy = tierPolicy,
                    discardBoost = discardBoost,
                    maxDim = maxDim,
                    highlightTransparent = highlightTransparent,
                    outItems = scratchDrawItems,
                )
            ) {
                anyPendingTextures = true
            }
        }
        return anyPendingTextures
    }

    private fun buildDrawItemsForObject(
        tex: GlesTextureCache,
        localId: Long,
        d: GlesDrawnObject,
        o: SimObject,
        fogEye: Vec3,
        budget: AdaptiveFrameGovernor.BudgetSnapshot,
        tierPolicy: RenderTierPolicy,
        discardBoost: Int,
        maxDim: Int,
        highlightTransparent: Boolean,
        outItems: MutableList<GlesDrawItem<GlesMeshBuffer>>,
    ): Boolean {
        pendingTextureIndex.clearObject(localId)
        var anyPendingTextures = false
        d.hasTransparentFace = false
        val dx = d.worldCenterPos.x - fogEye.x
        val dy = d.worldCenterPos.y - fogEye.y
        val dz = d.worldCenterPos.z - fogEye.z
        val distSq = dx * dx + dy * dy + dz * dz
        val distMeters = sqrt(distSq)
        val radMeters = d.worldHalfExtents.length().coerceAtLeast(0.5f)
        val isJelly = d.appliedJellyDoll
        val avatarAppState = if (o.isAvatar) session.scene.avatarAppearance(o.fullId) else null
        val ownerAv = if (!o.isAvatar) d.ownerAvatarLocalId?.let { session.scene.get(it) } else null
        val ownerAppState = ownerAv?.fullId?.let { session.scene.avatarAppearance(it) }
        val isAvatarOrAtt = o.isAvatar || ownerAv != null
        val targetDim = computeGlesTextureTargetDimension(
            d = d,
            distMeters = distMeters,
            maxDimension = maxDim,
            discardBoost = discardBoost,
            isAvatarOrAttachment = isAvatarOrAtt,
        )
        val prioTier =
            when {
                d.isSelfAvatar || d.isSelfAttachment -> PriorityTextureLoadQueue.TIER_SELF_AVATAR
                isAvatarOrAtt -> PriorityTextureLoadQueue.TIER_OTHER_AVATAR_OR_HUD
                distMeters <= 36f -> PriorityTextureLoadQueue.TIER_WORLD_NEAR
                else -> PriorityTextureLoadQueue.TIER_WORLD_DISTANT
            }

        if (o.isAvatar) {
            return appendAvatarDrawItems(
                tex = tex,
                localId = localId,
                d = d,
                o = o,
                fogEye = fogEye,
                isJelly = isJelly,
                avatarAppState = avatarAppState,
                distSq = distSq,
                radMeters = radMeters,
                targetDim = targetDim,
                prioTier = prioTier,
                governorTier = budget.tier,
                outItems = outItems,
            )
        }

        val dynamicSortCenter = if (d.hasLocalPosedCenter) d.localPosedCenter else null

        val isRiggedAttachmentGated = d.isRiggedAttachment &&
            ownerAv != null &&
            renderDebugFilter.isolatedLocalId != localId &&
            avatarRevealCoordinator.isAttachmentDisplayGated(ownerAv.localId)

        for (i in d.faces.indices) {
            val buf = d.faces[i]

            val app =
                if (o.isFoliage) {
                    FoliageMeshGenerator.defaultFaceAppearance(o, buf.faceIndex)
                } else {
                    o.textures?.face(buf.faceIndex) ?: d.apps.getOrNull(i)
                }
            val rgba = app?.color ?: floatArrayOf(1f, 1f, 1f, 1f)
            val rawAlpha = rgba.getOrElse(3) { 1f }

            val matId = o.materialIds.getOrNull(buf.faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
            val matOverride = session.scene.overridesFor(o.localId)?.get(buf.faceIndex)
            val pbr =
                if (pbrMaterialsEnabled && (matId != null || matOverride != null)) {
                    val fetched =
                        if (matId != null) {
                            materialFetcher?.request(matId)
                            val peeked = materialFetcher?.peek(matId)
                            if (peeked == null && materialFetcher != null &&
                                materialFetcher.failure(matId) == null
                            ) {
                                anyPendingTextures = true
                                hasPendingMaterialsInBuild = true
                            }
                            peeked
                        } else {
                            null
                        }
                    ResolvedPbr.resolve(fetched, matOverride)
                } else {
                    null
                }
            d.appliedPbrAlphaMode[i] = pbr?.alphaMode?.name

            val legacyMatId = app?.materialId?.takeUnless { it == FaceAppearance.NULL_ID }
            val localLegacyMat = session.scene.localLegacyMaterialsFor(o.localId)?.get(buf.faceIndex)
            val legacyMat =
                if (localLegacyMat != null) {
                    localLegacyMat
                } else if (legacyMatId != null) {
                    legacyMaterialFetcher?.request(legacyMatId)
                    val peeked = legacyMaterialFetcher?.peek(legacyMatId)
                    if (peeked == null && legacyMaterialFetcher != null &&
                        legacyMaterialFetcher.isPending(legacyMatId)
                    ) {
                        anyPendingTextures = true
                        hasPendingMaterialsInBuild = true
                    }
                    peeked
                } else {
                    null
                }

            val alpha =
                if (pbr != null) {
                    (rawAlpha * pbr.baseColor.getOrElse(3) { 1f }).coerceIn(0f, 1f)
                } else {
                    rawAlpha
                }
            d.appliedFaceAlpha[i] = alpha

            val rawTexId = if (app?.hasTexture == true) app.textureId else null
            val mediaId = o.mediaTextureIds.getOrNull(buf.faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
            val rawEffectiveId = effectiveBaseColorTexture(pbr, rawTexId, mediaId)
            val ownerBomOverride: ((Int) -> UUID?)? = if (ownerAv != null && ownerAv.fullId == session.selfId) {
                session.localTextures::resolveBomOverride
            } else {
                null
            }
            val resolvedBase =
                AvatarAppearanceResolver.resolveFaceTexture(
                    id = rawEffectiveId,
                    hasOwnerAvatar = ownerAv != null,
                    state = ownerAppState,
                    avatarObjectTextures = ownerAv?.textures,
                    localBomOverride = ownerBomOverride,
                )
            val isBom = resolvedBase.isBom
            val isInvisibleTex = resolvedBase.isInvisible
            val effectiveTexId = resolvedBase.textureId
            d.appliedIsBom[i] = isBom
            touchIfUnbound(tex, d.appliedTextureIds[i], effectiveTexId)
            d.appliedTextureIds[i] = effectiveTexId

            val highPrioTex = auroraSettings.progressiveAvatarStreaming && ownerAv != null

            fun loadSlotTexture(
                slotTexId: UUID?,
                allowCompactRgb565: Boolean = true,
                slotTargetDim: Int = targetDim,
                colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
                usage: TextureUsage = defaultTextureUsage(colorSpace),
                slotMediaId: UUID? = null,
            ): GlesTexture? = resolveGlesFaceSlotTexture(
                textures = tex,
                slotTexId = slotTexId,
                mediaId = slotMediaId,
                isJelly = isJelly,
                priorityTier = prioTier,
                distanceSq = distSq,
                targetMaxDimension = slotTargetDim,
                highPriority = highPrioTex,
                colorSpace = colorSpace,
                allowCompactRgb565 = allowCompactRgb565,
                usage = usage,
                onPendingTexture = {
                    anyPendingTextures = true
                    if (slotTexId != null) pendingTextureIndex.record(slotTexId, localId)
                },
            )

            val destroyEpochBeforeFace = textureDestroyEpoch
            var glesTex =
                resolveGlesFaceBaseTexture(
                    textures = tex,
                    effectiveTexId = effectiveTexId,
                    mediaId = mediaId,
                    isJelly = isJelly,
                    isInvisibleTex = isInvisibleTex,
                    priorityTier = prioTier,
                    distanceSq = distSq,
                    targetMaxDimension = targetDim,
                    highPriority = highPrioTex,
                    colorSpace = TextureColorSpace.SRGB,
                    onPendingTexture = {
                        anyPendingTextures = true
                        if (effectiveTexId != null) pendingTextureIndex.record(effectiveTexId, localId)
                    },
                )
            val hidden =
                WorldRenderOptimization.shouldHideTransparentFace(
                    hud = false,
                    isInvisibleTexture = isInvisibleTex,
                    alpha = alpha,
                    isBom = isBom,
                    pbrAlphaMode = pbr?.alphaMode,
                    textureFullyTransparent = glesTex?.isFullyTransparent == true,
                    legacyAlphaMode = legacyMat?.diffuseAlphaMode,
                )
            if (isRiggedAttachmentGated) {
                // Priority texture fetches ran above; suppress premature attachment display while owner is LOADING.
                d.appliedHidden[i] = true
                d.appliedShaderPath[i] = "gated_avatar_loading"
                continue
            }
            if (hidden && !highlightTransparent) {
                d.appliedHidden[i] = true
                touchIfUnbound(tex, d.appliedNormalIds[i], null)
                touchIfUnbound(tex, d.appliedMrIds[i], null)
                touchIfUnbound(tex, d.appliedEmissiveIds[i], null)
                touchIfUnbound(tex, d.appliedOcclusionIds[i], null)
                touchIfUnbound(tex, d.appliedSpecularIds[i], null)
                touchIfUnbound(tex, d.appliedSpecularColorIds[i], null)
                d.appliedNormalIds[i] = null
                d.appliedMrIds[i] = null
                d.appliedEmissiveIds[i] = null
                d.appliedOcclusionIds[i] = null
                d.appliedSpecularIds[i] = null
                d.appliedSpecularColorIds[i] = null
                continue
            }
            if (hidden && highlightTransparent) {
                d.appliedHidden[i] = false
                d.hasTransparentFace = true
                touchIfUnbound(tex, d.appliedNormalIds[i], null)
                touchIfUnbound(tex, d.appliedMrIds[i], null)
                touchIfUnbound(tex, d.appliedEmissiveIds[i], null)
                touchIfUnbound(tex, d.appliedOcclusionIds[i], null)
                touchIfUnbound(tex, d.appliedSpecularIds[i], null)
                touchIfUnbound(tex, d.appliedSpecularColorIds[i], null)
                d.appliedNormalIds[i] = null
                d.appliedMrIds[i] = null
                d.appliedEmissiveIds[i] = null
                d.appliedOcclusionIds[i] = null
                d.appliedSpecularIds[i] = null
                d.appliedSpecularColorIds[i] = null
                val faceBones = d.faceBoneScratch?.getOrNull(i) ?: d.boneScratch
                val faceBoneCount = d.faceBoneCounts?.getOrNull(i) ?: d.boneCount
                val canDrawRigged = d.isGpuSkinned && buf.isRigged && faceBones != null && faceBoneCount > 0
                val localSortCenterX = if (dynamicSortCenter == null) buf.boundsCenter.x else 0f
                val localSortCenterY = if (dynamicSortCenter == null) buf.boundsCenter.y else 0f
                val localSortCenterZ = if (dynamicSortCenter == null) buf.boundsCenter.z else 0f
                val itemDistSq =
                    computeGlesDrawItemDistSq(
                        modelMatrix = d.tx,
                        camX = fogEye.x,
                        camY = fogEye.y,
                        camZ = fogEye.z,
                        localSortCenterX = localSortCenterX,
                        localSortCenterY = localSortCenterY,
                        localSortCenterZ = localSortCenterZ,
                        dynamicLocalSortCenter = dynamicSortCenter,
                    )
                val highlightItem =
                    GlesDrawItem(
                        localId = localId,
                        mesh = buf,
                        modelMatrix = d.tx,
                        textureGlId = tex.whiteTextureId,
                        colorR = 1.0f,
                        colorG = 0.12f,
                        colorB = 0.12f,
                        colorA = 0.45f,
                        repeatU = 1f,
                        repeatV = 1f,
                        offsetU = 0f,
                        offsetV = 0f,
                        cosRot = 1f,
                        sinRot = 0f,
                        alphaCutoff = 0f,
                        glow = 0.15f,
                        fullbright = true,
                        isTransparent = true,
                        isRigged = canDrawRigged,
                        boneMatrices = if (canDrawRigged) faceBones else null,
                        boneCount = if (canDrawRigged) faceBoneCount else 0,
                        distSq = itemDistSq,
                        skeletonGroupKey = if (canDrawRigged) (d.ownerAvatarLocalId ?: localId) else 0L,
                        doubleSided = true,
                        faceIndex = buf.faceIndex,
                        worldBoundingRadius =
                        if ((d.isAnimesh || d.isRiggedAttachment) && !canDrawRigged) {
                            radMeters + GLES_RIGGED_SHADOW_RADIUS_PADDING_METERS
                        } else {
                            radMeters
                        },
                        localSortCenterX = localSortCenterX,
                        localSortCenterY = localSortCenterY,
                        localSortCenterZ = localSortCenterZ,
                        dynamicLocalSortCenter = dynamicSortCenter,
                    )
                d.appliedShaderPath[i] = "gles_highlight_transparent"
                outItems += highlightItem
                continue
            }
            d.appliedHidden[i] = false

            var normalTex: GlesTexture? = null
            var mrTex: GlesTexture? = null
            var emissiveTex: GlesTexture? = null
            var occlusionTex: GlesTexture? = null
            var specularTex: GlesTexture? = null
            var specularColorTex: GlesTexture? = null
            var normalId: UUID? = null
            var mrId: UUID? = null
            var emissiveId: UUID? = null
            var occlusionId: UUID? = null
            var specularId: UUID? = null
            var specularColorId: UUID? = null
            var specularMode = SpecularChannelMode.NONE
            var splitSpecKey: SplitSpecularKey? = null
            var splitSpecEntry: GlesSplitSpecularCache.Entry? = null
            val hadSecondaryBound =
                d.appliedNormalIds[i] != null ||
                    d.appliedMrIds[i] != null ||
                    d.appliedEmissiveIds[i] != null ||
                    d.appliedOcclusionIds[i] != null ||
                    d.appliedSpecularIds[i] != null ||
                    d.appliedSpecularColorIds[i] != null
            val secondaryPolicy =
                SharedSecondaryMaterialMapPolicy.resolve(
                    tierPolicy = tierPolicy,
                    budget = budget,
                    baseTargetDimension = targetDim,
                    distanceMeters = distMeters,
                    currentlyBound = hadSecondaryBound,
                )
            val es3Pipeline = useEs3Pipeline
            if (es3Pipeline && !isJelly && secondaryPolicy.allowSecondaryMaps) {
                normalId =
                    resolveGlesNormalTextureId(
                        isEs3 = es3Pipeline,
                        isJelly = isJelly,
                        pbr = pbr,
                        legacyMaterial = legacyMat,
                        mediaTextureId = mediaId,
                        hasOwnerAvatar = ownerAv != null,
                        ownerAppearance = ownerAppState,
                        ownerAvatarTextures = ownerAv?.textures,
                        localBomOverride = ownerBomOverride,
                    )
                mrId =
                    resolveGlesMrOrSpecTextureId(
                        isEs3 = es3Pipeline,
                        isJelly = isJelly,
                        pbr = pbr,
                        legacyMaterial = legacyMat,
                        mediaTextureId = mediaId,
                        hasOwnerAvatar = ownerAv != null,
                        ownerAppearance = ownerAppState,
                        ownerAvatarTextures = ownerAv?.textures,
                        localBomOverride = ownerBomOverride,
                    )
                occlusionId =
                    resolveGlesOcclusionTextureId(
                        isEs3 = es3Pipeline,
                        isJelly = isJelly,
                        pbr = pbr,
                        mediaTextureId = mediaId,
                        hasOwnerAvatar = ownerAv != null,
                        ownerAppearance = ownerAppState,
                        ownerAvatarTextures = ownerAv?.textures,
                        localBomOverride = ownerBomOverride,
                    )
                specularId =
                    if (pbr != null) {
                        AvatarAppearanceResolver.resolveSecondaryTexture(
                            id = pbr.specularTextureId,
                            hasOwnerAvatar = ownerAv != null,
                            state = ownerAppState,
                            avatarObjectTextures = ownerAv?.textures,
                            localBomOverride = ownerBomOverride,
                        )
                    } else {
                        null
                    }
                specularColorId =
                    if (pbr != null) {
                        AvatarAppearanceResolver.resolveSecondaryTexture(
                            id = pbr.specularColorTextureId,
                            hasOwnerAvatar = ownerAv != null,
                            state = ownerAppState,
                            avatarObjectTextures = ownerAv?.textures,
                            localBomOverride = ownerBomOverride,
                        )
                    } else {
                        null
                    }
                specularMode =
                    if (pbr != null) {
                        SpecularChannelMode.derive(
                            specularTextureId = specularId,
                            specularTextureTransform = pbr.specularTextureTransform,
                            specularColorTextureId = specularColorId,
                            specularColorTextureTransform = pbr.specularColorTextureTransform,
                        )
                    } else {
                        SpecularChannelMode.NONE
                    }
                if (pbr != null) {
                    val rawEmissiveId = effectiveSlotTexture(pbr, TextureSlot.EMISSIVE, mediaId)
                    emissiveId =
                        AvatarAppearanceResolver.resolveSecondaryTexture(
                            id = rawEmissiveId,
                            hasOwnerAvatar = ownerAv != null,
                            state = ownerAppState,
                            avatarObjectTextures = ownerAv?.textures,
                            localBomOverride = ownerBomOverride,
                        )
                }
                touchIfUnbound(tex, d.appliedNormalIds[i], normalId)
                touchIfUnbound(tex, d.appliedMrIds[i], mrId)
                touchIfUnbound(tex, d.appliedEmissiveIds[i], emissiveId)
                touchIfUnbound(tex, d.appliedOcclusionIds[i], occlusionId)
                touchIfUnbound(tex, d.appliedSpecularIds[i], specularId)
                touchIfUnbound(tex, d.appliedSpecularColorIds[i], specularColorId)
                d.appliedNormalIds[i] = normalId
                d.appliedMrIds[i] = mrId
                d.appliedEmissiveIds[i] = emissiveId
                d.appliedOcclusionIds[i] = occlusionId
                d.appliedSpecularIds[i] = specularId
                d.appliedSpecularColorIds[i] = specularColorId
                val secTargetDim = secondaryPolicy.targetMaxDimension
                normalTex =
                    loadSlotTexture(
                        normalId,
                        allowCompactRgb565 = false,
                        slotTargetDim = secTargetDim,
                        usage = TextureUsage.TANGENT_NORMAL,
                    )
                mrTex = loadSlotTexture(mrId, allowCompactRgb565 = false, slotTargetDim = secTargetDim)
                occlusionTex =
                    if (occlusionId != null && occlusionId == mrId) {
                        mrTex
                    } else {
                        loadSlotTexture(
                            occlusionId,
                            allowCompactRgb565 = false,
                            slotTargetDim = secTargetDim,
                            colorSpace = TextureColorSpace.LINEAR,
                        )
                    }
                emissiveTex = loadSlotTexture(
                    emissiveId,
                    slotTargetDim = secTargetDim,
                    colorSpace = TextureColorSpace.SRGB,
                    slotMediaId = mediaId,
                )
                specularTex = loadSlotTexture(
                    specularId,
                    allowCompactRgb565 = false,
                    slotTargetDim = secTargetDim,
                    colorSpace = TextureColorSpace.SRGB,
                    slotMediaId = mediaId,
                )
                specularColorTex =
                    if (specularColorId != null && specularColorId == specularId) {
                        specularTex
                    } else {
                        loadSlotTexture(
                            specularColorId,
                            allowCompactRgb565 = false,
                            slotTargetDim = secTargetDim,
                            colorSpace = TextureColorSpace.SRGB,
                            slotMediaId = mediaId,
                        )
                    }
                if (specularMode == SpecularChannelMode.SPLIT && specularId != null && specularColorId != null && pbr != null) {
                    val key = SplitSpecularKey(
                        specularTextureId = specularId,
                        specularTextureTransform = pbr.specularTextureTransform,
                        specularColorTextureId = specularColorId,
                        specularColorTextureTransform = pbr.specularColorTextureTransform,
                        targetMaxDimension = secTargetDim,
                    )
                    splitSpecKey = key
                    val packedCpu = splitSpecularPackCache.getOrEnqueue(
                        key = key,
                        fetchUncompressed = { id, dim -> textureFetcher.awaitTexture(id, dim) },
                    )
                    if (packedCpu != null) {
                        splitSpecEntry = splitSpecularGpuCache.getOrUpload(
                            key = key,
                            packed = packedCpu,
                            useSrgbInternalFormat = es3Pipeline,
                        )
                    }
                }
            } else {
                touchIfUnbound(tex, d.appliedNormalIds[i], null)
                touchIfUnbound(tex, d.appliedMrIds[i], null)
                touchIfUnbound(tex, d.appliedEmissiveIds[i], null)
                touchIfUnbound(tex, d.appliedOcclusionIds[i], null)
                touchIfUnbound(tex, d.appliedSpecularIds[i], null)
                touchIfUnbound(tex, d.appliedSpecularColorIds[i], null)
                d.appliedNormalIds[i] = null
                d.appliedMrIds[i] = null
                d.appliedEmissiveIds[i] = null
                d.appliedOcclusionIds[i] = null
                d.appliedSpecularIds[i] = null
                d.appliedSpecularColorIds[i] = null
                normalTex = null
                mrTex = null
                emissiveTex = null
                occlusionTex = null
                specularTex = null
                specularColorTex = null
            }
            if (textureDestroyEpoch != destroyEpochBeforeFace) {
                val hadDiffuse = glesTex != null
                val hadNormal = normalTex != null
                val hadMr = mrTex != null
                val hadEmissive = emissiveTex != null
                val hadOcclusion = occlusionTex != null
                val hadSpecular = specularTex != null
                val hadSpecularColor = specularColorTex != null
                glesTex = if (isInvisibleTex) null else effectiveTexId?.let { tex.peekResident(it, colorSpace = TextureColorSpace.SRGB) }
                normalTex = normalId?.let {
                    tex.peekResident(
                        it,
                        colorSpace = TextureColorSpace.LINEAR,
                        usage = TextureUsage.TANGENT_NORMAL,
                        allowCompactRgb565 = false,
                    )
                }
                mrTex = mrId?.let { tex.peekResident(it, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false) }
                occlusionTex = occlusionId?.let { tex.peekResident(it, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false) }
                emissiveTex = emissiveId?.let { tex.peekResident(it, colorSpace = TextureColorSpace.SRGB) }
                specularTex = specularId?.let {
                    tex.peekResident(it, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = false)
                }
                specularColorTex =
                    when {
                        specularColorId == null -> null
                        specularColorId == specularId -> specularTex
                        else -> tex.peekResident(specularColorId, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = false)
                    }
                if ((hadDiffuse && glesTex == null) ||
                    (hadNormal && normalTex == null) ||
                    (hadMr && mrTex == null) ||
                    (hadOcclusion && occlusionTex == null) ||
                    (hadEmissive && emissiveTex == null) ||
                    (hadSpecular && specularTex == null) ||
                    (hadSpecularColor && specularColorTex == null)
                ) {
                    anyPendingTextures = true
                    retainedDrawCache.invalidate()
                }
            }

            val isFoliageCard = FoliageMeshGenerator.isFoliageCardFace(o.pcode, buf.faceIndex)
            val effectivePbrAlphaMode =
                pbr?.alphaMode ?: if (isFoliageCard && legacyMat?.diffuseAlphaMode == null) AlphaMode.MASK else null
            val effectivePbrAlphaCutoff =
                if (pbr?.alphaMode != null) pbr.alphaCutoff else FoliageMeshGenerator.FOLIAGE_ALPHA_CUTOFF
            val resolvedAlpha =
                AlphaResolver.resolve(
                    hud = false,
                    isInvisibleTexture = isInvisibleTex,
                    faceAlpha = alpha,
                    isBom = isBom,
                    textureHasAlpha = glesTex?.hasAlpha == true,
                    textureFullyTransparent = glesTex?.isFullyTransparent == true,
                    pbrAlphaMode = effectivePbrAlphaMode,
                    pbrAlphaCutoff = effectivePbrAlphaCutoff,
                    legacyAlphaMode = legacyMat?.diffuseAlphaMode,
                    legacyAlphaCutoff = legacyMat?.normalizedAlphaCutoff ?: 0f,
                )
            val isTransparent = resolvedAlpha.isBlended
            val alphaCutoff = if (resolvedAlpha.isMasked) resolvedAlpha.alphaCutoff else 0f
            if (isTransparent) d.hasTransparentFace = true
            val fullbright = resolveGlesFaceFullbright(
                appFullbright = app?.fullbright == true,
                pbr = pbr,
                isJelly = isJelly,
            )
            val rot = app?.rotation ?: 0f
            val glowVal = if (glowOn) (app?.glow ?: 0f) else 0f

            val faceTexGen = (app?.texGen ?: FaceAppearance.TEX_GEN_DEFAULT) and FaceAppearance.TEM_TEX_GEN_MASK
            val faceShininess = LegacySurfaceMaterial.normalizedShininess(app?.shininess ?: 0)
            val faceBumpiness = LegacySurfaceMaterial.normalizedBumpiness(app?.bumpiness ?: 0)
            val effectiveLegacyBump =
                if (
                    pbrMaterialsEnabled &&
                    es3Pipeline &&
                    !isJelly &&
                    secondaryPolicy.allowSecondaryMaps &&
                    normalTex == null
                ) {
                    resolveEffectiveLegacyBumpiness(
                        pbr = pbr,
                        legacyMaterial = legacyMat,
                        bumpiness = faceBumpiness,
                        hud = false,
                        allowSecondaryMaps = secondaryPolicy.allowSecondaryMaps,
                    )
                } else {
                    LegacySurfaceMaterial.BUMP_NONE
                }
            val isMediaBase = mediaId != null && effectiveTexId == mediaId
            val fallbackBumpEntry = if (effectiveLegacyBump != LegacySurfaceMaterial.BUMP_NONE) {
                legacyBumpCache.getOrCreate(
                    bumpiness = effectiveLegacyBump,
                    diffuseTextureId = if (isMediaBase) null else effectiveTexId,
                    textures = tex,
                    priorityTier = prioTier,
                    distanceSq = distSq,
                )
            } else {
                null
            }
            if (LegacySurfaceMaterial.isLuminanceBump(effectiveLegacyBump) &&
                !isMediaBase &&
                effectiveTexId != null &&
                fallbackBumpEntry == null &&
                !tex.failed(effectiveTexId)
            ) {
                anyPendingTextures = true
                pendingTextureIndex.record(effectiveTexId, localId)
            }
            if (textureDestroyEpoch != destroyEpochBeforeFace) {
                val hadDiffuse = glesTex != null
                val hadNormal = normalTex != null
                val hadMr = mrTex != null
                val hadEmissive = emissiveTex != null
                val hadOcclusion = occlusionTex != null
                val hadSpecular = specularTex != null
                glesTex = if (isInvisibleTex) null else effectiveTexId?.let { tex.peekResident(it, colorSpace = TextureColorSpace.SRGB) }
                normalTex = normalId?.let {
                    tex.peekResident(
                        it,
                        colorSpace = TextureColorSpace.LINEAR,
                        usage = TextureUsage.TANGENT_NORMAL,
                        allowCompactRgb565 = false,
                    )
                }
                mrTex = mrId?.let { tex.peekResident(it, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false) }
                occlusionTex = occlusionId?.let { tex.peekResident(it, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false) }
                emissiveTex = emissiveId?.let { tex.peekResident(it, colorSpace = TextureColorSpace.SRGB) }
                val hadSpecularColor = specularColorTex != null
                specularTex = specularId?.let {
                    tex.peekResident(it, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = false)
                }
                specularColorTex =
                    when {
                        specularColorId == null -> null
                        specularColorId == specularId -> specularTex
                        else -> tex.peekResident(specularColorId, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = false)
                    }
                if ((hadDiffuse && glesTex == null) ||
                    (hadNormal && normalTex == null) ||
                    (hadMr && mrTex == null) ||
                    (hadOcclusion && occlusionTex == null) ||
                    (hadEmissive && emissiveTex == null) ||
                    (hadSpecular && specularTex == null) ||
                    (hadSpecularColor && specularColorTex == null)
                ) {
                    anyPendingTextures = true
                    retainedDrawCache.invalidate()
                }
            }
            val liveSplitSpecEntry = splitSpecKey?.let { splitSpecularGpuCache.peek(it) } ?: splitSpecEntry
            val effectiveSpecSel = resolveProgressiveSpecular(
                mode = specularMode,
                specularTexture = specularTex?.let { GlesSpecularBinding(it.glId, it.isTopDown, it.isSrgb) },
                specularTransform = pbr?.specularTextureTransform ?: TextureTransform(),
                specularColorTexture = specularColorTex?.let { GlesSpecularBinding(it.glId, it.isTopDown, it.isSrgb) },
                specularColorTransform = pbr?.specularColorTextureTransform ?: TextureTransform(),
                packedTexture = liveSplitSpecEntry?.let { GlesSpecularBinding(it.glId, it.isTopDown, it.isSrgb) },
                packedTransform = liveSplitSpecEntry?.outputTransform,
            )
            val effectiveNormalGlId = normalTex?.glId ?: fallbackBumpEntry?.glId ?: 0
            val effectiveHasNormalMap = normalTex != null || fallbackBumpEntry != null
            val effectiveNormalFlipY = normalTex?.isTopDown ?: fallbackBumpEntry?.isTopDown ?: false

            val resolvedFaceMat =
                resolveGlesFaceMaterial(
                    pbr = pbr,
                    legacyMaterial = legacyMat,
                    isJelly = isJelly,
                    shininess = faceShininess,
                    bumpiness = if (effectiveHasNormalMap) faceBumpiness else LegacySurfaceMaterial.BUMP_NONE,
                    pbrMaterialsEnabled = pbrMaterialsEnabled,
                    allowClearcoatSheen = isGlesClearcoatSheenAllowed(deviceTier = deviceTier),
                )
            val drawColor = GlesPbrColorSpace.resolveDrawColor(app, resolvedFaceMat.effectivePbr, isJelly)
            val effectiveAlpha = if (resolvedAlpha.isOpaque) 1f else alpha
            val faceBones = d.faceBoneScratch?.getOrNull(i) ?: d.boneScratch
            val faceBoneCount = d.faceBoneCounts?.getOrNull(i) ?: d.boneCount
            val canDrawRigged = d.isGpuSkinned && buf.isRigged && faceBones != null && faceBoneCount > 0

            val highlightFace = highlightTransparent && (isTransparent || alpha < 0.99f)
            if (highlightFace) d.hasTransparentFace = true
            val diffuseAlphaPolicy =
                when {
                    isJelly || highlightFace || isTransparent -> GlesDiffuseAlphaPolicy.FIXED

                    effectivePbrAlphaMode != null -> GlesDiffuseAlphaPolicy.FIXED

                    legacyMat?.diffuseAlphaMode != null && legacyMat.diffuseAlphaMode != LegacyAlphaMode.BLEND ->
                        GlesDiffuseAlphaPolicy.FIXED

                    highlightTransparent -> GlesDiffuseAlphaPolicy.REBUILD_ON_ALPHA

                    else -> GlesDiffuseAlphaPolicy.BLEND_ON_ALPHA
                }
            val shadowRadius =
                if ((d.isAnimesh || d.isRiggedAttachment) && !canDrawRigged) {
                    radMeters + GLES_RIGGED_SHADOW_RADIUS_PADDING_METERS
                } else {
                    radMeters
                }
            val pendingSpecularTextureId =
                if (effectiveSpecSel.usingPackedRgba) {
                    null
                } else {
                    specularColorId ?: specularId
                }
            val pendingSpecularChannelMask =
                when {
                    pendingSpecularTextureId == null -> effectiveSpecSel.channelMask

                    specularMode == SpecularChannelMode.ALPHA_ONLY -> SpecularChannelMode.MASK_ALPHA

                    specularMode == SpecularChannelMode.RGB_ONLY -> SpecularChannelMode.MASK_RGB

                    specularMode == SpecularChannelMode.PACKED_RGBA -> SpecularChannelMode.MASK_RGBA

                    specularMode == SpecularChannelMode.SPLIT ->
                        if (pendingSpecularTextureId == specularColorId) {
                            SpecularChannelMode.MASK_RGB
                        } else {
                            SpecularChannelMode.MASK_ALPHA
                        }

                    else -> SpecularChannelMode.MASK_NONE
                }
            val pendingSpecularKhr =
                when {
                    effectiveSpecSel.texture != null -> effectiveSpecSel.transform

                    pendingSpecularTextureId == null -> resolvedFaceMat.specularKhr

                    specularMode == SpecularChannelMode.ALPHA_ONLY ->
                        pbr?.specularTextureTransform ?: resolvedFaceMat.specularKhr

                    specularMode == SpecularChannelMode.RGB_ONLY ||
                        specularMode == SpecularChannelMode.PACKED_RGBA ->
                        pbr?.specularColorTextureTransform ?: resolvedFaceMat.specularKhr

                    specularMode == SpecularChannelMode.SPLIT ->
                        if (pendingSpecularTextureId == specularColorId) {
                            pbr?.specularColorTextureTransform ?: resolvedFaceMat.specularKhr
                        } else {
                            pbr?.specularTextureTransform ?: resolvedFaceMat.specularKhr
                        }

                    else -> resolvedFaceMat.specularKhr
                }
            val localSortCenterX = if (dynamicSortCenter == null) buf.boundsCenter.x else 0f
            val localSortCenterY = if (dynamicSortCenter == null) buf.boundsCenter.y else 0f
            val localSortCenterZ = if (dynamicSortCenter == null) buf.boundsCenter.z else 0f
            val itemDistSq =
                computeGlesDrawItemDistSq(
                    modelMatrix = d.tx,
                    camX = fogEye.x,
                    camY = fogEye.y,
                    camZ = fogEye.z,
                    localSortCenterX = localSortCenterX,
                    localSortCenterY = localSortCenterY,
                    localSortCenterZ = localSortCenterZ,
                    dynamicLocalSortCenter = dynamicSortCenter,
                )
            val drawItem =
                if (highlightFace) {
                    GlesDrawItem(
                        localId = localId,
                        mesh = buf,
                        modelMatrix = d.tx,
                        textureGlId = tex.whiteTextureId,
                        colorR = 1.0f,
                        colorG = 0.12f,
                        colorB = 0.12f,
                        colorA = 0.45f,
                        repeatU = 1f,
                        repeatV = 1f,
                        offsetU = 0f,
                        offsetV = 0f,
                        cosRot = 1f,
                        sinRot = 0f,
                        alphaCutoff = 0f,
                        glow = 0.15f,
                        fullbright = true,
                        isTransparent = true,
                        isRigged = canDrawRigged,
                        boneMatrices = if (canDrawRigged) faceBones else null,
                        boneCount = if (canDrawRigged) faceBoneCount else 0,
                        distSq = itemDistSq,
                        skeletonGroupKey = if (canDrawRigged) (d.ownerAvatarLocalId ?: localId) else 0L,
                        doubleSided = true,
                        faceIndex = buf.faceIndex,
                        worldBoundingRadius = shadowRadius,
                        localSortCenterX = localSortCenterX,
                        localSortCenterY = localSortCenterY,
                        localSortCenterZ = localSortCenterZ,
                        dynamicLocalSortCenter = dynamicSortCenter,
                    )
                } else {
                    GlesDrawItem(
                        localId = localId,
                        mesh = buf,
                        modelMatrix = d.tx,
                        textureGlId = glesTex?.glId ?: tex.whiteTextureId,
                        colorR = drawColor[0],
                        colorG = drawColor[1],
                        colorB = drawColor[2],
                        colorA = effectiveAlpha,
                        repeatU = app?.repeatU ?: 1f,
                        repeatV = app?.repeatV ?: 1f,
                        offsetU = app?.offsetU ?: 0f,
                        offsetV = app?.offsetV ?: 0f,
                        cosRot = cos(rot),
                        sinRot = sin(rot),
                        texGen = faceTexGen,
                        shininess = faceShininess,
                        bumpiness = faceBumpiness,
                        alphaCutoff = alphaCutoff,
                        glow = glowVal,
                        fullbright = fullbright,
                        isTransparent = isTransparent,
                        isRigged = canDrawRigged,
                        boneMatrices = if (canDrawRigged) faceBones else null,
                        boneCount = if (canDrawRigged) faceBoneCount else 0,
                        distSq = itemDistSq,
                        skeletonGroupKey = if (canDrawRigged) (d.ownerAvatarLocalId ?: localId) else 0L,
                        isPbr = resolvedFaceMat.isPbr,
                        metallic = resolvedFaceMat.metallic,
                        roughness = resolvedFaceMat.roughness,
                        emissiveR = resolvedFaceMat.emissiveR,
                        emissiveG = resolvedFaceMat.emissiveG,
                        emissiveB = resolvedFaceMat.emissiveB,
                        normalScale = resolvedFaceMat.normalScale,
                        occlusionStrength = resolvedFaceMat.occlusionStrength,
                        ior = resolvedFaceMat.ior,
                        specularFactor = resolvedFaceMat.specularFactor,
                        specularColorR = resolvedFaceMat.specularColorR,
                        specularColorG = resolvedFaceMat.specularColorG,
                        specularColorB = resolvedFaceMat.specularColorB,
                        clearcoatFactor = resolvedFaceMat.clearcoatFactor,
                        clearcoatRoughnessFactor = resolvedFaceMat.clearcoatRoughnessFactor,
                        sheenColorR = resolvedFaceMat.sheenColorR,
                        sheenColorG = resolvedFaceMat.sheenColorG,
                        sheenColorB = resolvedFaceMat.sheenColorB,
                        sheenRoughnessFactor = resolvedFaceMat.sheenRoughnessFactor,
                        avatarSkinSubsurface =
                        !isJelly &&
                            !isTransparent &&
                            isNonPbrBomSkinFace(
                                isBom = isBom,
                                bomSlot = resolvedBase.bomSlot,
                                pbr = pbr,
                                legacyMaterial = legacyMat,
                                hud = false,
                                fullbright = fullbright,
                                shininess = faceShininess,
                            ),
                        doubleSided = resolvedFaceMat.doubleSided,
                        normalTexGlId = effectiveNormalGlId,
                        mrTexGlId = mrTex?.glId ?: 0,
                        emissiveTexGlId = emissiveTex?.glId ?: 0,
                        occlusionTexGlId = occlusionTex?.glId ?: 0,
                        specularTexGlId = effectiveSpecSel.texture?.glId ?: 0,
                        hasNormalMap = effectiveHasNormalMap,
                        hasMrMap = mrTex != null,
                        hasEmissiveMap = emissiveTex != null,
                        hasOcclusionMap = occlusionTex != null,
                        hasSpecularMap = effectiveSpecSel.texture != null,
                        textureFlipY = glesTex?.isTopDown == true,
                        normalTexFlipY = effectiveNormalFlipY,
                        mrTexFlipY = mrTex?.isTopDown == true,
                        emissiveTexFlipY = emissiveTex?.isTopDown == true,
                        occlusionTexFlipY = occlusionTex?.isTopDown == true,
                        specularTexFlipY = effectiveSpecSel.texture?.isTopDown == true,
                        textureIsSrgb = glesTex?.isSrgb == true,
                        emissiveTexIsSrgb = emissiveTex?.isSrgb == true,
                        specularTexIsSrgb = effectiveSpecSel.texture?.isSrgb == true,
                        specularChannelMask = effectiveSpecSel.channelMask,
                        pendingSpecularChannelMask = pendingSpecularChannelMask,
                        baseKhr = resolvedFaceMat.baseKhr,
                        normalKhr = resolvedFaceMat.normalKhr,
                        mrKhr = resolvedFaceMat.mrKhr,
                        emissiveKhr = resolvedFaceMat.emissiveKhr,
                        occlusionKhr = resolvedFaceMat.occlusionKhr,
                        specularKhr = pendingSpecularKhr,
                        legacySpecularMode = resolvedFaceMat.legacySpecularMode,
                        legacyNormalUv = resolvedFaceMat.legacyNormalUv,
                        emissiveMask = resolvedFaceMat.emissiveMask,
                        specColorR = resolvedFaceMat.specColorR,
                        specColorG = resolvedFaceMat.specColorG,
                        specColorB = resolvedFaceMat.specColorB,
                        specExp = resolvedFaceMat.specExp,
                        envIntensity = resolvedFaceMat.envIntensity,
                        textureAnim = resolveFaceTextureAnim(o.textureAnim, buf.faceIndex),
                        textureAnimStartNanos = o.textureAnimStartNanos,
                        faceIndex = buf.faceIndex,
                        baseRotation = rot,
                        worldBoundingRadius = shadowRadius,
                        diffuseTextureId = if (!isJelly && !isInvisibleTex) effectiveTexId else null,
                        normalTextureId = normalId,
                        mrTextureId = mrId,
                        emissiveTextureId = emissiveId,
                        occlusionTextureId = occlusionId,
                        specularTextureId = pendingSpecularTextureId,
                        diffuseAlphaPolicy = diffuseAlphaPolicy,
                        isMirror = o.reflectionProbe?.isMirror == true,
                        localSortCenterX = localSortCenterX,
                        localSortCenterY = localSortCenterY,
                        localSortCenterZ = localSortCenterZ,
                        dynamicLocalSortCenter = dynamicSortCenter,
                    )
                }
            d.appliedShaderPath[i] = if (highlightFace) "gles_highlight_transparent" else GlesDrawListPlanner.resolveShaderPathLabel(drawItem)
            outItems += drawItem
        }
        return anyPendingTextures
    }

    private fun resolveResidentTextureBinding(
        tex: GlesTextureCache,
        id: UUID,
        slot: GlesTextureSlot,
    ): GlesResolvedTextureBinding? {
        val glesTex =
            when (slot) {
                GlesTextureSlot.DIFFUSE -> tex.peekResident(id, colorSpace = TextureColorSpace.SRGB)

                GlesTextureSlot.NORMAL -> tex.peekResident(
                    id,
                    colorSpace = TextureColorSpace.LINEAR,
                    usage = TextureUsage.TANGENT_NORMAL,
                    allowCompactRgb565 = false,
                )

                GlesTextureSlot.METALLIC_ROUGHNESS, GlesTextureSlot.OCCLUSION -> tex.peekResident(
                    id,
                    colorSpace = TextureColorSpace.LINEAR,
                    allowCompactRgb565 = false,
                )

                GlesTextureSlot.EMISSIVE -> tex.peekResident(id, colorSpace = TextureColorSpace.SRGB)

                GlesTextureSlot.SPECULAR -> tex.peekResident(
                    id,
                    colorSpace = TextureColorSpace.SRGB,
                    allowCompactRgb565 = false,
                )
            } ?: return null
        if (glesTex.glId == 0) return null
        return GlesResolvedTextureBinding(
            glId = glesTex.glId,
            isTopDown = glesTex.isTopDown,
            hasAlpha = glesTex.hasAlpha,
            isFullyTransparent = glesTex.isFullyTransparent,
            isSrgb = glesTex.isSrgb,
        )
    }

    private fun schedulePredictiveTexturePreloadAsync(
        tex: GlesTextureCache,
        nowNanos: Long,
    ) = predictivePreloadCoordinator.scheduleAsync(
        nowNanos,
        currentBudget.predictivePreloadsAllowed,
        predictiveTexturePreloadingEnabled,
        lastCameraPose,
        aspect,
        fovDegrees,
        effectiveDrawDistanceMeters(),
        effectiveBatterySaver,
        tex::isResidentFull,
    )

    private fun runPredictiveTexturePreload(
        tex: GlesTextureCache,
        nowNanos: Long,
    ) {
        val warmed =
            predictivePreloadCoordinator.run(
                nowNanos = nowNanos,
                allowed = currentBudget.predictivePreloadsAllowed,
                enabled = predictiveTexturePreloadingEnabled,
                pose = lastCameraPose,
                aspect = aspect,
                fovDegrees = fovDegrees,
                drawDistanceMeters = effectiveDrawDistanceMeters(),
                batterySaver = effectiveBatterySaver,
                isResidentFull = tex::isResidentFull,
                warmReadyPrefetches = tex::warmReadyPrefetches,
                warmPreviewMip = tex::warmPreviewMip,
                isResident = { tex.peekResident(it) != null },
                recordPrefetchUsageHint = tex::recordPrefetchHint,
                warmPreviewMipWithUsageHint = tex::warmPreviewMip,
            )
        if (warmed > 0 &&
            hasPendingDrawTextures &&
            retainedDrawCache.rebindPendingResidentTextures(
                whiteTextureId = tex.whiteTextureId,
                resolveBinding = { id, slot -> resolveResidentTextureBinding(tex, id, slot) },
                onItemBecameTransparent = { id -> drawn[id]?.hasTransparentFace = true },
            )
        ) {
            retainedDrawCache.invalidate()
        }
    }

    private fun uploadKhrUniform(
        slot: Int,
        xLoc: Int,
        rLoc: Int,
        khr: TextureTransform?,
    ) {
        val ou = khr?.offsetU ?: 0f
        val ov = khr?.offsetV ?: 0f
        val su = khr?.scaleU ?: 1f
        val sv = khr?.scaleV ?: 1f
        if (drawShadowState.shouldUploadKhrXform(slot, xLoc, ou, ov, su, sv)) {
            GLES20.glUniform4f(xLoc, ou, ov, su, sv)
        }
        val rot = khr?.rotation ?: 0f
        if (drawShadowState.shouldUploadKhrRot(slot, rLoc, rot)) {
            if (rot != 0f) {
                GLES20.glUniform2f(rLoc, cos(rot), sin(rot))
            } else {
                GLES20.glUniform2f(rLoc, 1f, 0f)
            }
        }
    }

    private fun activateBucketProgram(
        prog: GlesProgram,
        isSilhouetteProg: Boolean,
        isLitProg: Boolean,
        isTransparentPass: Boolean,
        isEs3: Boolean,
        uboReady: Boolean,
        shadowActive: Boolean,
        shadowTexel: Float,
        directToneMap: Boolean,
        toneMapFlag: Float,
        fogCol: FloatArray,
        cameraPos: FloatArray,
        viewProj: FloatArray,
        tex: GlesTextureCache,
        env: GlesEnvironmentPasses,
        aurora: AuroraAtmosphereFrame,
    ) {
        prog.use()
        drawShadowState.reset()
        val premulAlphaLoc = prog.uPremulAlphaLoc
        if (premulAlphaLoc >= 0) {
            GLES20.glUniform1f(premulAlphaLoc, if (isTransparentPass) 1f else 0f)
        }
        if (!isSilhouetteProg) {
            if (drawShadowState.shouldActivateTextureUnit(0)) {
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            }
            GLES20.glUniform1i(prog.uniform("uTex"), 0)
        }
        if (isEs3 && isSilhouetteProg) {
            val linearOutLoc = prog.uniform("uLinearOutput")
            if (linearOutLoc >= 0) {
                GLES20.glUniform1f(linearOutLoc, if (!directToneMap) 1f else 0f)
            }
        }
        if (isEs3 && isLitProg) {
            bindGlesLitEs3MapsShadowAndProjectors(
                program = prog,
                shadowActive = shadowActive,
                shadowMapTexId = env.shadowMapTexId,
                whiteTextureId = tex.whiteTextureId,
                lightViewProjMatrix = env.lightViewProjMatrix,
                shadowTexel = shadowTexel,
                projectors = activeProjectors,
                projectorUniformBuffers = projectorUniformBuffers,
                activateTextureUnit = { unit ->
                    if (drawShadowState.shouldActivateTextureUnit(unit)) {
                        GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit)
                    }
                },
            )
            val skyIbl = skyIblManager
            val activateUnit: (Int) -> Unit = { unit ->
                if (drawShadowState.shouldActivateTextureUnit(unit)) {
                    GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit)
                }
            }
            if (skyIbl != null) {
                skyIbl.bindForProgram(
                    program = prog,
                    envMapUnit = GlesSkyIblManager.LIT_IBL_ENV_TEXTURE_UNIT,
                    brdfLutUnit = GlesSkyIblManager.LIT_BRDF_LUT_TEXTURE_UNIT,
                    ambiance = localProbeAmbiance.currentAmbiance,
                    activateTextureUnit = activateUnit,
                )
                skyIbl.bindLocalBoxProbeForProgram(
                    program = prog,
                    localProbeTexId = if (offscreenReflectionPassActive) 0 else activeLocalProbeTexId,
                    uniforms = if (offscreenReflectionPassActive) null else activeLocalProbeUniforms,
                    localProbeUnit = GlesSkyIblManager.LIT_LOCAL_PROBE_TEXTURE_UNIT,
                    activateTextureUnit = activateUnit,
                )
            } else {
                GlesSkyIblManager.bindDisabledForProgram(
                    program = prog,
                    envMapUnit = GlesSkyIblManager.LIT_IBL_ENV_TEXTURE_UNIT,
                    brdfLutUnit = GlesSkyIblManager.LIT_BRDF_LUT_TEXTURE_UNIT,
                    activateTextureUnit = activateUnit,
                )
                val probeWeightLoc = prog.uniform(LocalBoxProbeBindingLogic.PARAM_WEIGHT)
                if (probeWeightLoc >= 0) GLES20.glUniform1f(probeWeightLoc, 0f)
                val localProbeLoc = prog.uniform("uLocalProbeMap")
                if (localProbeLoc >= 0) {
                    activateUnit(GlesSkyIblManager.LIT_LOCAL_PROBE_TEXTURE_UNIT)
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_CUBE_MAP, 0)
                    GLES20.glUniform1i(localProbeLoc, GlesSkyIblManager.LIT_LOCAL_PROBE_TEXTURE_UNIT)
                    activateUnit(0)
                }
            }
            val mirrorMapLoc = prog.uniform("uMirrorMap")
            if (mirrorMapLoc >= 0) {
                val mirrorTexId = if (!offscreenReflectionPassActive) {
                    planarMirrorPass?.reflectionTextureId?.takeIf { it != 0 } ?: tex.whiteTextureId
                } else {
                    tex.whiteTextureId
                }
                activateUnit(GlesSkyIblManager.LIT_PLANAR_MIRROR_TEXTURE_UNIT)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, mirrorTexId)
                GLES20.glUniform1i(mirrorMapLoc, GlesSkyIblManager.LIT_PLANAR_MIRROR_TEXTURE_UNIT)
                activateUnit(0)
            }
            val mirrorParamsLoc = prog.uMirrorParamsLoc
            if (mirrorParamsLoc >= 0) {
                GLES20.glUniform4f(mirrorParamsLoc, 0f, 0f, 0f, 0f)
            }
            lastItemMirrorActive = false
        }
        if (!prog.usesFrameUbo || !uboReady) {
            val vpLoc = prog.uniform("uViewProj")
            if (vpLoc >= 0) GLES20.glUniformMatrix4fv(vpLoc, 1, false, viewProj, 0)
            val camLoc = prog.uniform("uCameraPos")
            if (camLoc >= 0) GLES20.glUniform3fv(camLoc, 1, cameraPos, 0)
            if (!isSilhouetteProg) {
                GLES20.glUniform3fv(prog.uniform("uFogColor"), 1, fogCol, 0)
                GLES20.glUniform1f(prog.uniform("uFogDensity"), aurora.skyFogDensity)
                GLES20.glUniform1f(prog.uniform("uFogHeightFalloff"), aurora.skyFogHeightFalloff)
                GLES20.glUniform1f(prog.uniform("uBloomStrength"), aurora.bloomStrength)
                GLES20.glUniform1f(prog.uniform("uToneMapEnabled"), toneMapFlag)
                GLES20.glUniform1f(prog.uniform("uWaterHeight"), lighting.waterHeight)
                GLES20.glUniform3fv(prog.uniform("uWaterFogColor"), 1, lighting.fogColor, 0)
                GLES20.glUniform1f(prog.uniform("uWaterFogDensity"), lighting.fogDensity)
                GLES20.glUniform1f(prog.uniform("uWaterFogKS"), lighting.fogKS)
            }
            if (isLitProg) {
                GLES20.glUniform3fv(prog.uniform("uLightDir"), 1, lighting.lightDir, 0)
                GLES20.glUniform3fv(prog.uniform("uLightColor"), 1, lighting.lightColor, 0)
                GLES20.glUniform3fv(prog.uniform("uAmbientColor"), 1, lighting.ambient, 0)
                GLES20.glUniform3fv(prog.uniform("uFogInscatterColor"), 1, aurora.fogInscatterColor, 0)
                val clampedLights = activeLights.size.coerceIn(0, GlesShaderCatalog.MAX_POINT_LIGHTS_ES2)
                GLES20.glUniform1i(prog.uniform("uLightCount"), clampedLights)
                if (clampedLights > 0) {
                    val posRangeLoc = prog.uniform("uLightPosRange")
                    if (posRangeLoc >= 0) {
                        GLES20.glUniform4fv(posRangeLoc, clampedLights, lightPosRangeBuf, 0)
                    }
                    val colorIntLoc = prog.uniform("uLightColorInt")
                    if (colorIntLoc >= 0) {
                        GLES20.glUniform4fv(colorIntLoc, clampedLights, lightColorIntBuf, 0)
                    }
                }
            }
        }
    }

    private fun bindBucketItemMaterial(
        prog: GlesProgram,
        item: GlesDrawItem<GlesMeshBuffer>,
        isEs3: Boolean,
        isLitProg: Boolean,
        tex: GlesTextureCache,
        uploadModel: Boolean,
    ) {
        val glTexId = if (item.textureGlId != 0) item.textureGlId else tex.whiteTextureId
        if (glTexId != bucketBoundTextures[0]) {
            if (drawShadowState.shouldActivateTextureUnit(0)) {
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            }
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, glTexId)
            bucketBoundTextures[0] = glTexId
        }
        if (isEs3 && isLitProg) {
            val normGlId =
                if (item.hasNormalMap && item.normalTexGlId != 0) {
                    item.normalTexGlId
                } else {
                    tex.whiteTextureId
                }
            if (normGlId != bucketBoundTextures[1]) {
                if (drawShadowState.shouldActivateTextureUnit(1)) {
                    GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
                }
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, normGlId)
                bucketBoundTextures[1] = normGlId
            }
            val mrGlId = if (item.hasMrMap && item.mrTexGlId != 0) item.mrTexGlId else tex.whiteTextureId
            if (mrGlId != bucketBoundTextures[2]) {
                if (drawShadowState.shouldActivateTextureUnit(2)) {
                    GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
                }
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, mrGlId)
                bucketBoundTextures[2] = mrGlId
            }
            val emGlId =
                if (item.hasEmissiveMap && item.emissiveTexGlId != 0) {
                    item.emissiveTexGlId
                } else {
                    tex.whiteTextureId
                }
            if (emGlId != bucketBoundTextures[3]) {
                if (drawShadowState.shouldActivateTextureUnit(3)) {
                    GLES20.glActiveTexture(GLES20.GL_TEXTURE3)
                }
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, emGlId)
                bucketBoundTextures[3] = emGlId
            }
            val occlusionMode = resolveGlesOcclusionMode(item)
            val occGlId =
                if (occlusionMode == LitMaterial.OCCLUSION_MODE_SEPARATE &&
                    item.hasOcclusionMap &&
                    item.occlusionTexGlId != 0
                ) {
                    item.occlusionTexGlId
                } else {
                    tex.whiteTextureId
                }
            if (occGlId != bucketBoundTextures[4]) {
                if (drawShadowState.shouldActivateTextureUnit(8)) {
                    GLES20.glActiveTexture(GLES20.GL_TEXTURE8)
                }
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, occGlId)
                bucketBoundTextures[4] = occGlId
            }
            val useSpecularMap = !item.legacySpecularMode && item.hasSpecularMap && item.specularTexGlId != 0
            val specGlId = if (useSpecularMap) item.specularTexGlId else tex.whiteTextureId
            if (specGlId != bucketBoundTextures[5]) {
                if (drawShadowState.shouldActivateTextureUnit(12)) {
                    GLES20.glActiveTexture(GLES20.GL_TEXTURE12)
                }
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, specGlId)
                bucketBoundTextures[5] = specGlId
            }
            val pbrParamsLoc = prog.uPbrParamsLoc
            val isPbrFlag = if (item.isPbr) 1f else 0f
            if (drawShadowState.shouldUploadPbrParams(pbrParamsLoc, item.metallic, item.roughness, isPbrFlag)) {
                GLES20.glUniform4f(pbrParamsLoc, item.metallic, item.roughness, isPbrFlag, 0f)
            }
            val pbrFlagsLoc = prog.uPbrMapFlagsLoc
            if (drawShadowState.shouldUploadPbrMapFlags(
                    pbrFlagsLoc,
                    item.hasNormalMap,
                    item.hasMrMap,
                    item.hasEmissiveMap,
                    occlusionMode,
                )
            ) {
                GLES20.glUniform4f(
                    pbrFlagsLoc,
                    if (item.hasNormalMap) 1f else 0f,
                    if (item.hasMrMap) 1f else 0f,
                    if (item.hasEmissiveMap) 1f else 0f,
                    occlusionMode,
                )
            }
            val pbrFlipLoc = prog.uPbrMapFlipYLoc
            val normalFlip = item.hasNormalMap && item.normalTexGlId != 0 && item.normalTexFlipY
            val mrFlip = item.hasMrMap && item.mrTexGlId != 0 && item.mrTexFlipY
            val emissiveFlip = item.hasEmissiveMap && item.emissiveTexGlId != 0 && item.emissiveTexFlipY
            val occlusionFlip =
                occlusionMode == LitMaterial.OCCLUSION_MODE_SEPARATE &&
                    item.hasOcclusionMap &&
                    item.occlusionTexGlId != 0 &&
                    item.occlusionTexFlipY
            if (drawShadowState.shouldUploadPbrMapFlipY(
                    pbrFlipLoc,
                    normalFlip,
                    mrFlip,
                    emissiveFlip,
                    occlusionFlip,
                )
            ) {
                GLES20.glUniform4f(
                    pbrFlipLoc,
                    if (normalFlip) 1f else 0f,
                    if (mrFlip) 1f else 0f,
                    if (emissiveFlip) 1f else 0f,
                    if (occlusionFlip) 1f else 0f,
                )
            }
            val specMapParamsLoc = prog.uSpecularMapParamsLoc
            val specularFlip = useSpecularMap && item.specularTexFlipY
            val specularTexLinear = useSpecularMap && !item.specularTexIsSrgb
            val specularChannelMask = if (useSpecularMap) item.specularChannelMask else SpecularChannelMode.MASK_NONE
            if (drawShadowState.shouldUploadSpecularMapParams(
                    specMapParamsLoc,
                    useSpecularMap,
                    specularFlip,
                    specularTexLinear,
                    specularChannelMask,
                )
            ) {
                GLES20.glUniform4f(
                    specMapParamsLoc,
                    if (useSpecularMap) 1f else 0f,
                    if (specularFlip) 1f else 0f,
                    if (specularTexLinear) 1f else 0f,
                    specularChannelMask,
                )
            }
            val normalScaleLoc = prog.uNormalScaleLoc
            if (drawShadowState.shouldUploadNormalScale(normalScaleLoc, item.normalScale)) {
                GLES20.glUniform1f(normalScaleLoc, item.normalScale)
            }
            val occlusionStrengthLoc = prog.uOcclusionStrengthLoc
            if (drawShadowState.shouldUploadOcclusionStrength(occlusionStrengthLoc, item.occlusionStrength)) {
                GLES20.glUniform1f(occlusionStrengthLoc, item.occlusionStrength)
            }
            val iorLoc = prog.uIorLoc
            if (drawShadowState.shouldUploadIor(iorLoc, item.ior)) {
                GLES20.glUniform1f(iorLoc, item.ior)
            }
            val gltfSpecularLoc = prog.uGltfSpecularLoc
            if (drawShadowState.shouldUploadGltfSpecular(
                    gltfSpecularLoc,
                    item.specularColorR,
                    item.specularColorG,
                    item.specularColorB,
                    item.specularFactor,
                )
            ) {
                GLES20.glUniform4f(
                    gltfSpecularLoc,
                    item.specularColorR,
                    item.specularColorG,
                    item.specularColorB,
                    item.specularFactor,
                )
            }
            val allowLayeredPbr = isGlesClearcoatSheenAllowed(
                deviceTier = deviceTier,
                batterySaverEnabled = effectiveBatterySaver,
                budgetTier = currentBudget.tier,
                thermalThrottling = appliedThermalTier != ThermalHeadroomTier.NORMAL,
            )
            uploadGlesClearcoatSheenUniforms(
                drawShadowState = drawShadowState,
                clearCoatLoc = prog.uClearCoatParamsLoc,
                sheenLoc = prog.uSheenParamsLoc,
                clearcoatFactor = item.clearcoatFactor,
                clearcoatRoughnessFactor = item.clearcoatRoughnessFactor,
                sheenColorR = item.sheenColorR,
                sheenColorG = item.sheenColorG,
                sheenColorB = item.sheenColorB,
                sheenRoughnessFactor = item.sheenRoughnessFactor,
                allowClearcoatSheen = allowLayeredPbr,
                uploadClearCoat = { loc, factor, roughness ->
                    GLES20.glUniform2f(loc, factor, roughness)
                },
                uploadSheen = { loc, r, g, b, roughness ->
                    GLES20.glUniform4f(loc, r, g, b, roughness)
                },
            )
            val allowAvatarSkinSubsurface = isGlesAvatarSkinSubsurfaceAllowed(
                deviceTier = deviceTier,
                batterySaverEnabled = effectiveBatterySaver,
                budgetTier = currentBudget.tier,
                thermalThrottling = appliedThermalTier != ThermalHeadroomTier.NORMAL,
            )
            uploadGlesAvatarSkinSubsurfaceUniforms(
                drawShadowState = drawShadowState,
                subsurfaceParamsLoc = prog.uSubsurfaceParamsLoc,
                subsurfaceColorLoc = prog.uSubsurfaceColorLoc,
                avatarSkinSubsurface = item.avatarSkinSubsurface,
                isTransparent = item.isTransparent,
                allowAvatarSkinSubsurface = allowAvatarSkinSubsurface,
                uploadSubsurfaceParams = { loc, thickness, power ->
                    GLES20.glUniform2f(loc, thickness, power)
                },
                uploadSubsurfaceColor = { loc, r, g, b ->
                    GLES20.glUniform3f(loc, r, g, b)
                },
            )
            uploadKhrUniform(
                GlesDrawShadowState.KHR_SLOT_BASE,
                prog.uKhrBaseXformLoc,
                prog.uKhrBaseRotLoc,
                item.baseKhr,
            )
            uploadKhrUniform(
                GlesDrawShadowState.KHR_SLOT_NORMAL,
                prog.uKhrNormalXformLoc,
                prog.uKhrNormalRotLoc,
                item.normalKhr,
            )
            uploadKhrUniform(
                GlesDrawShadowState.KHR_SLOT_MR,
                prog.uKhrMrXformLoc,
                prog.uKhrMrRotLoc,
                item.mrKhr,
            )
            uploadKhrUniform(
                GlesDrawShadowState.KHR_SLOT_EMISSIVE,
                prog.uKhrEmissiveXformLoc,
                prog.uKhrEmissiveRotLoc,
                item.emissiveKhr,
            )
            uploadKhrUniform(
                GlesDrawShadowState.KHR_SLOT_OCCLUSION,
                prog.uKhrOcclusionXformLoc,
                prog.uKhrOcclusionRotLoc,
                item.occlusionKhr,
            )
            uploadKhrUniform(
                GlesDrawShadowState.KHR_SLOT_SPECULAR,
                prog.uKhrSpecularXformLoc,
                prog.uKhrSpecularRotLoc,
                item.specularKhr,
            )
            val legacyNormalUvLoc = prog.uLegacyNormalUvLoc
            if (drawShadowState.shouldUploadLegacyNormalUv(legacyNormalUvLoc, item.legacyNormalUv)) {
                GLES20.glUniform1f(legacyNormalUvLoc, if (item.legacyNormalUv) 1f else 0f)
            }
            val legacySpecularModeLoc = prog.uLegacySpecularModeLoc
            if (drawShadowState.shouldUploadLegacySpecularMode(legacySpecularModeLoc, item.legacySpecularMode)) {
                GLES20.glUniform1f(legacySpecularModeLoc, if (item.legacySpecularMode) 1f else 0f)
            }
            val specColorLoc = prog.uSpecColorLoc
            if (drawShadowState.shouldUploadSpecColor(
                    specColorLoc,
                    item.specColorR,
                    item.specColorG,
                    item.specColorB,
                )
            ) {
                GLES20.glUniform3f(specColorLoc, item.specColorR, item.specColorG, item.specColorB)
            }
            val specExpLoc = prog.uSpecExpLoc
            if (drawShadowState.shouldUploadSpecExp(specExpLoc, item.specExp)) {
                GLES20.glUniform1f(specExpLoc, item.specExp)
            }
            val envIntensityLoc = prog.uEnvIntensityLoc
            if (drawShadowState.shouldUploadEnvIntensity(envIntensityLoc, item.envIntensity)) {
                GLES20.glUniform1f(envIntensityLoc, item.envIntensity)
            }
            val mirrorParamsLoc = prog.uMirrorParamsLoc
            if (mirrorParamsLoc >= 0) {
                val mirrorState = if (!offscreenReflectionPassActive && item.isMirror) {
                    planarMirrorPass?.bindingState
                } else {
                    null
                }
                if (mirrorState != null && mirrorState.isActiveFor(item.localId)) {
                    GLES20.glUniform4f(
                        mirrorParamsLoc,
                        1f,
                        mirrorState.currentStrength,
                        mirrorState.currentMaxLod,
                        0f,
                    )
                    val mirrorVpLoc = prog.uMirrorViewProjLoc
                    if (mirrorVpLoc >= 0) {
                        GLES20.glUniformMatrix4fv(mirrorVpLoc, 1, false, mirrorState.currentMatrix, 0)
                    }
                    lastItemMirrorActive = true
                } else if (lastItemMirrorActive) {
                    GLES20.glUniform4f(mirrorParamsLoc, 0f, 0f, 0f, 0f)
                    lastItemMirrorActive = false
                }
            }
        }
        val itemUsesEs3Shader = isEs3 && prog.isEs3Shader
        val emissiveLoc = prog.uEmissiveFactorLoc
        if (emissiveLoc >= 0) {
            GlesPbrColorSpace.resolveEmissiveUniform(item, itemUsesEs3Shader, emissiveUniformBuf)
            if (drawShadowState.shouldUploadEmissiveFactor(
                    emissiveLoc,
                    emissiveUniformBuf[0],
                    emissiveUniformBuf[1],
                    emissiveUniformBuf[2],
                )
            ) {
                GLES20.glUniform3f(emissiveLoc, emissiveUniformBuf[0], emissiveUniformBuf[1], emissiveUniformBuf[2])
            }
        }
        val emissiveMaskLoc = prog.uEmissiveMaskLoc
        if (drawShadowState.shouldUploadEmissiveMask(emissiveMaskLoc, item.emissiveMask)) {
            GLES20.glUniform1f(emissiveMaskLoc, if (item.emissiveMask) 1f else 0f)
        }
        if (uploadModel) {
            val modelLoc = prog.uModelLoc
            if (drawShadowState.shouldUploadModel(modelLoc, item.modelMatrix)) {
                GLES20.glUniformMatrix4fv(modelLoc, 1, false, item.modelMatrix, 0)
            }
        }
        val colorLoc = prog.uColorLoc
        if (colorLoc >= 0) {
            GlesPbrColorSpace.resolveColorUniform(item, itemUsesEs3Shader, colorUniformBuf)
            if (drawShadowState.shouldUploadColor(
                    colorLoc,
                    colorUniformBuf[0],
                    colorUniformBuf[1],
                    colorUniformBuf[2],
                    colorUniformBuf[3],
                )
            ) {
                GLES20.glUniform4f(
                    colorLoc,
                    colorUniformBuf[0],
                    colorUniformBuf[1],
                    colorUniformBuf[2],
                    colorUniformBuf[3],
                )
            }
        }
        val uvTransformLoc = prog.uUvTransformLoc
        val uvRotLoc = prog.uUvRotLoc
        if (item.textureAnim != null) {
            evaluateDrawItemUv(item, elapsedSeconds, uvAnimScratch, nowNanos = currentAnimNowNanos)
            val repU = uvAnimScratch[DRAW_UV_REPEAT_U]
            val repV = uvAnimScratch[DRAW_UV_REPEAT_V]
            val offU = uvAnimScratch[DRAW_UV_OFFSET_U]
            val offV = uvAnimScratch[DRAW_UV_OFFSET_V]
            if (drawShadowState.shouldUploadUvTransform(uvTransformLoc, repU, repV, offU, offV)) {
                GLES20.glUniform4f(uvTransformLoc, repU, repV, offU, offV)
            }
            val cosR = uvAnimScratch[DRAW_UV_COS_ROT]
            val sinR = uvAnimScratch[DRAW_UV_SIN_ROT]
            if (drawShadowState.shouldUploadUvRot(uvRotLoc, cosR, sinR)) {
                GLES20.glUniform2f(uvRotLoc, cosR, sinR)
            }
        } else {
            if (drawShadowState.shouldUploadUvTransform(
                    uvTransformLoc,
                    item.repeatU,
                    item.repeatV,
                    item.offsetU,
                    item.offsetV,
                )
            ) {
                GLES20.glUniform4f(uvTransformLoc, item.repeatU, item.repeatV, item.offsetU, item.offsetV)
            }
            if (drawShadowState.shouldUploadUvRot(uvRotLoc, item.cosRot, item.sinRot)) {
                GLES20.glUniform2f(uvRotLoc, item.cosRot, item.sinRot)
            }
        }
        val texFlipLoc = prog.uTexFlipYLoc
        val texFlip = item.textureGlId != 0 && item.textureFlipY
        if (drawShadowState.shouldUploadTexFlipY(texFlipLoc, texFlip)) {
            GLES20.glUniform1f(texFlipLoc, if (texFlip) 1f else 0f)
        }
        val colorTexLinearLoc = prog.uColorTexLinearLoc
        val baseTexLinear = item.textureGlId != 0 && item.textureGlId != tex.whiteTextureId && !item.textureIsSrgb
        val emissiveTexLinear = item.hasEmissiveMap && item.emissiveTexGlId != 0 && !item.emissiveTexIsSrgb
        if (drawShadowState.shouldUploadColorTexLinear(colorTexLinearLoc, baseTexLinear, emissiveTexLinear)) {
            GLES20.glUniform2f(
                colorTexLinearLoc,
                if (baseTexLinear) 1f else 0f,
                if (emissiveTexLinear) 1f else 0f,
            )
        }
        val alphaCutoffLoc = prog.uAlphaCutoffLoc
        if (drawShadowState.shouldUploadAlphaCutoff(alphaCutoffLoc, item.alphaCutoff)) {
            GLES20.glUniform1f(alphaCutoffLoc, item.alphaCutoff)
        }
        val glowLoc = prog.uGlowLoc
        if (drawShadowState.shouldUploadGlow(glowLoc, item.glow)) {
            GLES20.glUniform1f(glowLoc, item.glow)
        }
        val fullbrightLoc = prog.uFullbrightLoc
        if (drawShadowState.shouldUploadFullbright(fullbrightLoc, item.fullbright)) {
            GLES20.glUniform1f(fullbrightLoc, if (item.fullbright) 1f else 0f)
        }
    }

    private fun drawBucketSingleItem(
        item: GlesDrawItem<GlesMeshBuffer>,
        activeProg: GlesProgram?,
        lib: GlesShaderLibrary,
        tex: GlesTextureCache,
        env: GlesEnvironmentPasses,
        aurora: AuroraAtmosphereFrame,
        directToneMap: Boolean,
        toneMapFlag: Float,
        fogCol: FloatArray,
        isTransparentPass: Boolean,
        isEs3: Boolean,
        uboReady: Boolean,
        shadowActive: Boolean,
        shadowTexel: Float,
        cameraPos: FloatArray,
        viewProj: FloatArray,
        counters: GlesFrameCounters?,
        wireframe: Boolean = false,
    ): GlesProgram? {
        val progId = GlesDrawListPlanner.resolveProgramId(item)
        val prog = lib[progId] ?: return activeProg
        val isSilhouetteProg = progId == GlesShaderProgramId.AVATAR_SILHOUETTE
        val isLitProg = progId != GlesShaderProgramId.PRIM_UNLIT && !isSilhouetteProg
        var currentProg = activeProg
        if (prog !== currentProg) {
            activateBucketProgram(
                prog = prog,
                isSilhouetteProg = isSilhouetteProg,
                isLitProg = isLitProg,
                isTransparentPass = isTransparentPass,
                isEs3 = isEs3,
                uboReady = uboReady,
                shadowActive = shadowActive,
                shadowTexel = shadowTexel,
                directToneMap = directToneMap,
                toneMapFlag = toneMapFlag,
                fogCol = fogCol,
                cameraPos = cameraPos,
                viewProj = viewProj,
                tex = tex,
                env = env,
                aurora = aurora,
            )
            currentProg = prog
        }

        if (item.isRigged && item.boneMatrices != null && item.boneCount > 0) {
            val count = minOf(item.boneCount, prog.maxBones)
            if (prog.usesBoneUbo && uboReady) {
                if (drawShadowState.shouldUploadBoneUbo(item.boneMatrices, count)) {
                    uniformBuffers.uploadBones(item.boneMatrices, count)
                }
            } else {
                val bonesLoc = prog.uBonesLoc
                if (drawShadowState.shouldUploadBones(bonesLoc, item.boneMatrices, count)) {
                    GLES20.glUniformMatrix4fv(bonesLoc, count, false, item.boneMatrices, 0)
                }
            }
        }

        if (isSilhouetteProg) {
            val modelLoc = prog.uModelLoc
            if (drawShadowState.shouldUploadModel(modelLoc, item.modelMatrix)) {
                GLES20.glUniformMatrix4fv(modelLoc, 1, false, item.modelMatrix, 0)
            }
            val silColorLoc = prog.uSilhouetteColorLoc
            if (silColorLoc >= 0) {
                GLES20.glUniform4f(
                    silColorLoc,
                    AvatarSilhouetteBindingLogic.DEFAULT_SILHOUETTE_R,
                    AvatarSilhouetteBindingLogic.DEFAULT_SILHOUETTE_G,
                    AvatarSilhouetteBindingLogic.DEFAULT_SILHOUETTE_B,
                    AvatarSilhouetteBindingLogic.DEFAULT_SILHOUETTE_A,
                )
            }
            val fillColorLoc = prog.uFillColorLoc
            if (fillColorLoc >= 0) {
                GLES20.glUniform4f(
                    fillColorLoc,
                    AvatarSilhouetteBindingLogic.DEFAULT_FILL_R,
                    AvatarSilhouetteBindingLogic.DEFAULT_FILL_G,
                    AvatarSilhouetteBindingLogic.DEFAULT_FILL_B,
                    AvatarSilhouetteBindingLogic.DEFAULT_FILL_A,
                )
            }
            resolveLiveGlesSilhouetteUniforms(
                item = item,
                liveSnapshot = avatarRevealCoordinator.snapshotFor(item.localId),
                outParams = silhouetteUniformScratch,
            )
            val silParamsLoc = prog.uSilhouetteParamsLoc
            if (silParamsLoc >= 0) {
                GLES20.glUniform4f(
                    silParamsLoc,
                    AvatarSilhouetteBindingLogic.DEFAULT_FRESNEL_POWER,
                    AvatarSilhouetteBindingLogic.DEFAULT_RIM_INTENSITY,
                    silhouetteUniformScratch[0],
                    silhouetteUniformScratch[1],
                )
            }
            val revealParamsLoc = prog.uRevealParamsLoc
            if (revealParamsLoc >= 0) {
                val useSkinFlag = if (item.isRigged && item.boneMatrices != null && item.boneCount > 0) 1f else 0f
                GLES20.glUniform4f(
                    revealParamsLoc,
                    silhouetteUniformScratch[2],
                    SharedAvatarRevealCoordinator.DEFAULT_REVEAL_EDGE_WIDTH_M,
                    item.silhouetteNormalOffset,
                    useSkinFlag,
                )
            }
            drawGlesItemWithCullPolicy(
                isTransparentPass = isTransparentPass,
                doubleSided = item.doubleSided,
                shadowState = drawShadowState,
                setCullEnabled = { enabled ->
                    if (enabled) GLES20.glEnable(GLES20.GL_CULL_FACE) else GLES20.glDisable(GLES20.GL_CULL_FACE)
                },
                setCullFaceMode = { mode -> GLES20.glCullFace(mode) },
                drawOnce = {
                    GlesGeometryBuilder.drawMesh(prog, item.mesh)
                    counters?.recordIndexedTriangles(item.mesh.indexCount)
                },
            )
            return currentProg
        }

        bindBucketItemMaterial(
            prog = prog,
            item = item,
            isEs3 = isEs3,
            isLitProg = isLitProg,
            tex = tex,
            uploadModel = true,
        )
        drawGlesItemWithCullPolicy(
            isTransparentPass = isTransparentPass,
            doubleSided = item.doubleSided,
            shadowState = drawShadowState,
            setCullEnabled = { enabled ->
                if (enabled) GLES20.glEnable(GLES20.GL_CULL_FACE) else GLES20.glDisable(GLES20.GL_CULL_FACE)
            },
            setCullFaceMode = { mode -> GLES20.glCullFace(mode) },
            drawOnce = {
                GlesGeometryBuilder.drawMesh(prog, item.mesh, wireframe = wireframe)
                counters?.recordIndexedTriangles(item.mesh.indexCount)
            },
        )
        return currentProg
    }

    private fun drawBucket(
        items: List<GlesDrawItem<GlesMeshBuffer>>,
        lib: GlesShaderLibrary,
        tex: GlesTextureCache,
        env: GlesEnvironmentPasses,
        aurora: AuroraAtmosphereFrame,
        directToneMap: Boolean,
        isTransparentPass: Boolean,
        cameraPos: FloatArray,
        viewProj: FloatArray = viewProjMat,
        batches: List<GlesInstanceBatch<GlesMeshBuffer>> = emptyList(),
        counters: GlesFrameCounters? = null,
        wireframe: Boolean = false,
    ) {
        val entryCullEnabled = true
        val entryCullFaceMode = GLES20.GL_BACK
        drawShadowState.beginPass(
            initialCullEnabled = entryCullEnabled,
            initialCullFaceMode = entryCullFaceMode,
        )
        var activeProg: GlesProgram? = null
        bucketBoundTextures.fill(-1)
        val fogCol = aurora.skyFogHorizonColor
        val toneMapFlag = if (directToneMap) 1f else 0f
        val isEs3 = useEs3Pipeline
        val uboReady = isEs3 && uniformBuffers.isReady
        val instanceUboReady = uboReady && uniformBuffers.isInstanceReady
        val shadowActive = isEs3 && env.shadowActiveThisFrame && env.shadowMapTexId != 0
        val shadowTexel = if (env.shadowMapSize > 0) 1f / env.shadowMapSize.toFloat() else 0.001f

        if (!isTransparentPass && batches.isNotEmpty()) {
            for (b in batches.indices) {
                val batch = batches[b]
                val batchItems = batch.items
                val rep = batch.representative
                val instProg =
                    if (instanceUboReady && batch.isInstanced && rep.mesh.vao != 0) {
                        lib.getInstanced(batch.programId)
                    } else {
                        null
                    }
                if (instProg != null && instProg.usesInstanceUbo) {
                    val isLitProg = batch.programId != GlesShaderProgramId.PRIM_UNLIT
                    if (instProg !== activeProg) {
                        activateBucketProgram(
                            prog = instProg,
                            isSilhouetteProg = false,
                            isLitProg = isLitProg,
                            isTransparentPass = false,
                            isEs3 = isEs3,
                            uboReady = uboReady,
                            shadowActive = shadowActive,
                            shadowTexel = shadowTexel,
                            directToneMap = directToneMap,
                            toneMapFlag = toneMapFlag,
                            fogCol = fogCol,
                            cameraPos = cameraPos,
                            viewProj = viewProj,
                            tex = tex,
                            env = env,
                            aurora = aurora,
                        )
                        activeProg = instProg
                    }
                    val wantCull = !rep.doubleSided
                    if (drawShadowState.shouldChangeCullFace(wantCull)) {
                        if (wantCull) GLES20.glEnable(GLES20.GL_CULL_FACE) else GLES20.glDisable(GLES20.GL_CULL_FACE)
                    }
                    if (wantCull && drawShadowState.shouldChangeCullFaceMode(GLES20.GL_BACK)) {
                        GLES20.glCullFace(GLES20.GL_BACK)
                    }
                    bindBucketItemMaterial(
                        prog = instProg,
                        item = rep,
                        isEs3 = isEs3,
                        isLitProg = isLitProg,
                        tex = tex,
                        uploadModel = false,
                    )
                    val uploaded = uniformBuffers.uploadInstances(batchItems)
                    if (uploaded == batch.instanceCount && GlesGeometryBuilder.drawMeshInstanced(rep.mesh, uploaded, wireframe = wireframe)) {
                        counters?.recordTriangles((rep.mesh.indexCount / 3) * uploaded)
                        continue
                    }
                }
                for (i in batchItems.indices) {
                    activeProg =
                        drawBucketSingleItem(
                            item = batchItems[i],
                            activeProg = activeProg,
                            lib = lib,
                            tex = tex,
                            env = env,
                            aurora = aurora,
                            directToneMap = directToneMap,
                            toneMapFlag = toneMapFlag,
                            fogCol = fogCol,
                            isTransparentPass = false,
                            isEs3 = isEs3,
                            uboReady = uboReady,
                            shadowActive = shadowActive,
                            shadowTexel = shadowTexel,
                            cameraPos = cameraPos,
                            viewProj = viewProj,
                            counters = counters,
                            wireframe = wireframe,
                        )
                }
            }
        } else {
            for (i in items.indices) {
                activeProg =
                    drawBucketSingleItem(
                        item = items[i],
                        activeProg = activeProg,
                        lib = lib,
                        tex = tex,
                        env = env,
                        aurora = aurora,
                        directToneMap = directToneMap,
                        toneMapFlag = toneMapFlag,
                        fogCol = fogCol,
                        isTransparentPass = isTransparentPass,
                        isEs3 = isEs3,
                        uboReady = uboReady,
                        shadowActive = shadowActive,
                        shadowTexel = shadowTexel,
                        cameraPos = cameraPos,
                        viewProj = viewProj,
                        counters = counters,
                        wireframe = wireframe,
                    )
            }
        }

        if (drawShadowState.shouldRestoreCullFaceMode()) {
            GLES20.glCullFace(entryCullFaceMode)
        }
        if (drawShadowState.shouldRestoreCullFace()) {
            if (entryCullEnabled) GLES20.glEnable(GLES20.GL_CULL_FACE) else GLES20.glDisable(GLES20.GL_CULL_FACE)
        }
        if (drawShadowState.shouldRestoreTextureUnit0()) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        }
    }

    private fun updateWornHuds() = hudControls.updateWornHuds(ownLocalId)

    private fun dispatchViewportTap(
        hostView: android.view.View,
        tapX: Float,
        tapY: Float,
    ): Boolean = viewportPicker.dispatchViewportTap(hostView, tapX, tapY)

    private fun buildVirtualAccessibilityNodes(
        width: Int,
        height: Int,
    ): List<VirtualWorldNode> {
        if (destroyed || width <= 0 || height <= 0) return emptyList()
        val isStereo = isEffectiveStereoPreviewActive(width)
        val hudNodes = if (isStereo) {
            emptyList()
        } else {
            hudPass?.virtualNodes(effectiveVisibleHudIds, ::hudTransformFor, width, height).orEmpty()
        }
        val stereoEyes = if (isStereo) {
            lastStereoEyes ?: cameraRig.resolveStereoEyes(
                Vec3(targetX, targetY, targetZ),
                headTrackingPaused = stereoHeadTrackingPaused,
            )
        } else {
            null
        }
        val activePose = stereoEyes?.first ?: lastCameraPose
        val vpWidth = if (isStereo) (width / 2).coerceAtLeast(1) else width
        val sceneNodes =
            GlesSceneDiagnostics.projectVirtualWorldNodes(
                session = session,
                pose = activePose,
                fovDegrees = fovDegrees,
                selfLocalId = ownLocalId,
                width = width,
                height = height,
                viewportOffsetX = 0,
                viewportWidth = vpWidth,
                nearPlane = CAMERA_NEAR,
                farPlane = CAMERA_FAR,
                strings = app.linkpoint.viewer.world.shared.VirtualAccessibilityStrings.fromContext(context),
            )
        if (hudNodes.isEmpty()) return sceneNodes
        val combined = ArrayList<VirtualWorldNode>(hudNodes.size + sceneNodes.size)
        combined.addAll(hudNodes)
        combined.addAll(sceneNodes)
        return combined
    }

    private fun handleVirtualNodeClick(
        node: VirtualWorldNode,
        width: Int,
        height: Int,
    ): Boolean {
        val sv = attachedSurface ?: return false
        return if (node.isHudPrim) {
            hudPass?.activateVirtualPrim(
                effectiveVisibleHudIds,
                ::hudTransformFor,
                node.localId,
                node.centerXPx,
                node.centerYPx,
                width,
                height,
            ) == true
        } else {
            dispatchViewportTap(sv, node.centerXPx, node.centerYPx)
        }
    }

    private fun isRiggedMeshObject(o: SimObject): Boolean = pickingSupport.isRiggedMeshObject(o)

    private fun pickTransformForObject(o: SimObject): Pair<Vec3, Quat>? = pickingSupport.pickTransformForObject(o)

    private fun cpuFacesForPick(
        o: SimObject,
        distance: Float,
    ): List<MeshFace>? = pickingSupport.cpuFacesForPick(o, distance)

    private fun syncVSyncAndDisplayInfo() {
        val telemetry = displayPowerMonitor.telemetry.value
        val force = vsyncDirty
        vsyncDirty = false
        val previousEffectiveArc = effectiveMaxAvatarComplexity()
        val syncResult = framePacing.syncDisplayTelemetry(
            telemetry = telemetry,
            vsyncMode = vsyncMode,
            frameRateCap = frameRateCap,
            batterySaverEnabled = batterySaverEnabled,
            forceSync = force,
        )
        if (syncResult.renderScaleDirty) {
            renderScaleDirty = true
        }
        if (syncResult.budgetTierChanged) {
            forceSync = true
        }
        lastEffectiveMaxAvatarComplexity = WorldRenderOptimization.reconcileEffectiveMaxAvatarComplexity(
            previousEffectiveCeiling = previousEffectiveArc,
            userMaxAvatarComplexity = avatarTracker.maxAvatarComplexity,
            avatarComplexityScale = currentBudget.avatarComplexityScale,
            deviceTier = deviceTier,
        ) {
            forceSync = true
        }
        if (syncResult.vsyncDirty) {
            presentationPacing.onVSyncDecisionChanged(syncResult.decision)
            val _ = glContext.setSwapInterval(
                GlesPresentationPacingPolicy.resolveFallbackSwapInterval(
                    decision = syncResult.decision,
                    supportsPresentationTime = glContext.supportsPresentationTime,
                ),
            )
            applySurfaceFrameRate(attachedSurface?.holder?.surface, syncResult.decision)
            performanceHintController.updateTargetFps(syncResult.decision.targetFps)
            stats = stats.copy(
                batterySaverActive = effectiveBatterySaver,
                vsyncStatus = syncResult.decision.statusBadge,
                targetFps = syncResult.decision.targetFps.roundToInt(),
            )
        }
        if (syncResult.preferPowerEfficiencyChanged || syncResult.vsyncDirty) {
            performanceHintController.setPreferPowerEfficiency(syncResult.preferPowerEfficiency)
        }
    }

    private fun applySurfaceFrameRate(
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
        val gpuMem = computeGpuMemoryBreakdown(GlesGpuMemoryBreakdown())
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

    private fun drainPendingTrimWhenStopped() {
        runGlesStoppedTrimDrain(
            destroyed = destroyed,
            isPending = pendingTrim.isPending,
            glInitialized = glInitialized,
            consumePendingTier = { val _ = pendingTrim.consumeTier() },
            makeCurrentOffscreenStatus = { glContext.makeCurrentOffscreenStatus() },
            drainTrim = { drainPendingTrim(fromStoppedHandler = true) },
            finishGl = { GLES20.glFinish() },
            onContextLost = ::handleContextLost,
        )
    }

    private fun drainPendingTrim(fromStoppedHandler: Boolean = false) {
        if (destroyed) return
        val trimTier = pendingTrim.consumeTier() ?: return
        runGlesMemoryTrim(
            tier = trimTier,
            protectActiveFrame = !fromStoppedHandler && started,
            trimTextures = { tier, protect -> textures?.trimMemory(tier, protectActiveFrame = protect) },
            trimAndSweepGeometry = { aggressive ->
                downgradeRemoteMorphedAvatarBodiesOnTrim()
                val activeBuffers = collectActiveMeshBuffers()
                primCache.trim(aggressive, activeBuffers)
                foliageCache.trim(aggressive, activeBuffers)
                meshCache.trim(aggressive, activeBuffers)
                riggedMeshCache.trim(aggressive, activeBuffers)
                sculptCache.trim(aggressive, activeBuffers)
                primCache.sweepPending(activeBuffers) { it.destroy() }
                foliageCache.sweepPending(activeBuffers) { it.destroy() }
                meshCache.sweepPending(activeBuffers) { it.destroy() }
                riggedMeshCache.sweepPending(activeBuffers) { it.destroy() }
                sculptCache.sweepPending(activeBuffers) { it.destroy() }
                if (!renderDebugFilter.showWireframe) {
                    for (buf in activeBuffers) {
                        buf.destroyWireframeBuffers()
                    }
                }
                if (aggressive || !renderDebugFilter.showPhysicsShapes) {
                    physicsOverlayRenderer.clearGpuResources()
                }
            },
            releaseParticleBuffers = { envPasses?.releaseParticleBuffers() },
            releaseWeatherBuffers = { envPasses?.releaseWeatherBuffers() },
            releaseTerrainStagingBuffers = { envPasses?.trimTerrainMemory(trimTier) },
            releaseGeometryScratchBuffers = { GlesGeometryBuilder.releaseScratchBuffers() },
            clearSculptFaceCache = { pickingSupport.clearSculptFaceCache() },
            releasePostTargets = ::releaseOffscreenPostTargets,
            releaseShadowTargets = { envPasses?.releaseShadowTargets() },
            trimSkyIbl = { aggressive -> skyIblManager?.trimMemory(aggressive) },
            trimSplitSpecular = { aggressive -> splitSpecularGpuCache.trimMemory(aggressive) },
            refreshGpuMemoryStats = ::refreshGpuMemoryStatsAfterTrim,
        )
        refreshStatsAfterTrim()
    }

    private fun downgradeRemoteMorphedAvatarBodiesOnTrim() {
        val isEs3 = useEs3Pipeline
        val maxBonesSupported = shaders?.maxBonesForRiggedMesh() ?: lastAppliedMaxBonesSupported
        if (maxBonesSupported <= 0) return
        val downgraded = SplitAvatarBodyOwnership.downgradeRemoteMorphedAvatars(
            drawn = drawn,
            isEligibleForDowngrade = { d ->
                !d.isSelfAvatar &&
                    d.isGpuSkinned &&
                    d.hasOwnedFaces &&
                    d.geometryKind == "AvatarBody"
            },
            downgradeEntry = { localId, current ->
                val maxBoneIdx = (current.boneCount - 1).coerceAtLeast(0)
                val cacheKey = GlesRiggedMeshCacheKey(
                    assetId = SharedGeometryKey.RiggedMesh.AVATAR_BODY_MESH_ASSET_ID,
                    lod = SharedGeometryKey.RiggedMesh.AVATAR_BODY_LOD,
                    maxBoneIndex = maxBoneIdx,
                    maxBonesLimit = maxBonesSupported,
                    isEs3 = isEs3,
                )
                val sharedNeutralBufs = riggedMeshCache[cacheKey] ?: return@downgradeRemoteMorphedAvatars false
                val sharedActiveJoints = if (current.faceActiveJoints != null) {
                    riggedCompactedActiveJoints[cacheKey]?.takeIf { it.size == sharedNeutralBufs.size }
                        ?: return@downgradeRemoteMorphedAvatars false
                } else {
                    null
                }
                val sharedBoneCounts = sharedActiveJoints?.let { joints ->
                    IntArray(sharedNeutralBufs.size) { idx -> joints[idx]?.size ?: 0 }
                }
                val replacement = GlesDrawnObject(
                    localId = current.localId,
                    signature = current.signature,
                    faces = sharedNeutralBufs,
                    apps = current.apps,
                    ownsFaces = false,
                    ownedFaces = null,
                    ownerAvatarLocalId = current.ownerAvatarLocalId,
                    jointBounds = current.jointBounds,
                    isGpuSkinned = sharedNeutralBufs.any { it.isRigged },
                    boneCount = sharedBoneCounts?.maxOrNull() ?: current.boneCount,
                    faceActiveJoints = sharedActiveJoints,
                    faceBoneCounts = sharedBoneCounts,
                    isSelfAvatar = false,
                    geometryKind = current.geometryKind,
                    localHalfExtents = current.localHalfExtents,
                ).apply {
                    current.tx.copyInto(tx)
                    worldCenterPos = current.worldCenterPos
                    worldCenterRot = current.worldCenterRot
                    appliedScale = current.appliedScale
                    worldHalfExtents = current.worldHalfExtents
                    appliedPoseRevision = current.appliedPoseRevision
                    appliedVertexMorphRevision = 0L
                    appliedVertexMorphs = ClassicVertexMorphWeights.NEUTRAL
                    appliedJellyDoll = current.appliedJellyDoll
                    boneScratch = current.boneScratch
                    fullBoneScratch = current.fullBoneScratch
                    faceBoneScratch = current.faceBoneScratch
                    hasTransparentFace = current.hasTransparentFace
                    val copyCount = minOf(faces.size, current.faces.size)
                    for (i in 0 until copyCount) {
                        appliedShaderPath[i] = current.appliedShaderPath[i]
                        appliedHidden[i] = current.appliedHidden[i]
                        appliedIsBom[i] = current.appliedIsBom[i]
                        appliedFaceAlpha[i] = current.appliedFaceAlpha[i]
                        appliedTextureIds[i] = current.appliedTextureIds[i]
                        appliedNormalIds[i] = current.appliedNormalIds[i]
                        appliedMrIds[i] = current.appliedMrIds[i]
                        appliedEmissiveIds[i] = current.appliedEmissiveIds[i]
                        appliedOcclusionIds[i] = current.appliedOcclusionIds[i]
                        appliedSpecularIds[i] = current.appliedSpecularIds[i]
                        appliedSpecularColorIds[i] = current.appliedSpecularColorIds[i]
                        appliedPbrAlphaMode[i] = current.appliedPbrAlphaMode[i]
                    }
                }
                drawn[localId] = replacement
                ownedDrawnGeometryTracker.onReplace(current, replacement)
                current.destroy()
                val _ = avatarTracker.resetRemoteVertexMorphToNeutral(localId)
                true
            },
        )
        if (downgraded > 0) {
            retainedDrawCache.invalidate()
            forceSync = true
        }
    }

    /**
     * [stats] VRAM fields are normally refreshed only by the render loop's
     * one-second FPS window, so after [stop] they keep reporting the
     * pre-trim value even though [drainPendingTrim] released the caches
     * and (on aggressive trim) the post/shadow pass targets. Recompute
     * them from live allocations so trim consumers (HUD, PSS soak evaluator)
     * see reclaimed residency instead of a stale pre-trim snapshot.
     */
    private fun refreshStatsAfterTrim() {
        val gpuMem = computeGpuMemoryBreakdown()
        val mib = 1024L * 1024L
        val trackedGpuMb = (gpuMem.totalBytes / mib).toInt()
        stats = stats.copy(
            vramUsedMb = trackedGpuMb,
            trackedGpuMemoryMb = trackedGpuMb,
            textureMemoryMb = (gpuMem.textureBytes / mib).toInt(),
            geometryMemoryMb = (gpuMem.geometryBytes / mib).toInt(),
            shadowBufferMemoryMb = (gpuMem.passBufferBytes / mib).toInt(),
        )
    }

    private fun refreshGpuMemoryStatsAfterTrim() {
        val tex = textures
        val gpuMem = computeGpuMemoryBreakdown()
        frameTelemetry.recordGpuMemory(
            textureBytes = gpuMem.textureBytes,
            geometryBytes = gpuMem.geometryBytes,
            shadowBufferBytes = gpuMem.passBufferBytes,
        )
        val snap = frameTelemetry.snapshot(System.nanoTime())
        stats =
            stats.copy(
                vramUsedMb = snap.trackedGpuMemoryMb,
                textureMemoryMb = snap.textureMemoryMb,
                geometryMemoryMb = snap.geometryMemoryMb,
                shadowBufferMemoryMb = snap.shadowBufferMemoryMb,
                trackedGpuMemoryMb = snap.trackedGpuMemoryMb,
                predictivePreloadedMips = tex?.previewMipCount ?: 0,
                predictiveUpgradedMips = tex?.upgradedOnGpuCount ?: 0,
                gpuTextureEvictions = tex?.gpuTextureEvictions ?: stats.gpuTextureEvictions,
                gpuTextureEvictedBytes = tex?.gpuTextureEvictedBytes ?: stats.gpuTextureEvictedBytes,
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

    private fun hasAllocatedOffscreenPostTargets(): Boolean = postBloomPass?.hasAllocatedTargets == true ||
        waterReflectionPass?.hasAllocatedTargets == true ||
        localProbeCapturePass?.hasAllocatedTargets == true ||
        planarMirrorPass?.hasAllocatedTargets == true ||
        envPasses?.hasAllocatedShadowTargets == true ||
        envPasses?.hasAllocatedTerrainPbrArrays == true

    private fun releaseOffscreenPostTargets() {
        postBloomPass?.releaseTargets()
        waterReflectionPass?.releaseTargets()
        localProbeCapturePass?.releaseTargets()
        planarMirrorPass?.releaseTargets()
        resetLocalProbeBindingState()
    }

    private fun resetLocalProbeBindingState() {
        activeLocalProbeTexId = 0
        activeLocalProbeUniforms = null
        localProbeCrossFade.reset()
    }

    private fun drainPendingBudget() {
        val budget = pendingBudget.consume() ?: return
        val effectiveBudget = if (budget.deviceTier == deviceTier) {
            budget
        } else {
            recomputeMemoryBudgetForDeviceTier(budget, deviceTier)
        }
        applyResolvedBudgetOnGlThread(effectiveBudget)
    }

    private fun applyResolvedBudgetOnGlThread(budget: MemoryBudgetProfile) {
        lastResolvedBudget = budget
        textures?.applyBudgetBytes(budget.gpuTextureBudgetBytes)
        splitSpecularGpuCache.resize(
            newMaxEntries = budget.gpuSplitSpecularCacheEntries,
            newMaxBytes = budget.gpuSplitSpecularCacheBytes,
        )
        val activeBuffers = collectActiveMeshBuffers()
        resizeAndSweepGpuGeometryCaches(
            budget = budget,
            primCache = primCache,
            foliageCache = foliageCache,
            meshCache = meshCache,
            riggedMeshCache = riggedMeshCache,
            sculptCache = sculptCache,
            activeEntries = activeBuffers,
        ) { it.destroy() }
    }

    private val pendingTextureEvictions = java.util.concurrent.ConcurrentLinkedQueue<UUID>()
    private val pendingLocalTextureEviction = java.util.concurrent.atomic.AtomicBoolean(false)
    private val pendingMeshEvictions = java.util.concurrent.ConcurrentLinkedQueue<UUID>()
    private val pendingLocalMeshEviction = java.util.concurrent.atomic.AtomicBoolean(false)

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

    private fun drainPendingGpuCacheFlush() {
        if (pendingLocalTextureEviction.getAndSet(false)) {
            val _ = textures?.evictLocalTextures()
        }
        while (true) {
            val id = pendingTextureEvictions.poll() ?: break
            val _ = textures?.evictTexture(id)
        }
        val evictAllLocalMeshes = pendingLocalMeshEviction.getAndSet(false)
        val evictedMeshIds = if (pendingMeshEvictions.isEmpty()) {
            emptySet()
        } else {
            HashSet<UUID>().apply {
                while (true) {
                    val id = pendingMeshEvictions.poll() ?: break
                    val _ = add(id)
                }
            }
        }
        if (evictAllLocalMeshes || evictedMeshIds.isNotEmpty()) {
            val evictedStrings = if (evictedMeshIds.isEmpty()) {
                emptySet()
            } else {
                evictedMeshIds.mapTo(HashSet(evictedMeshIds.size)) { it.toString() }
            }
            fun matchesEvictedMesh(assetId: UUID): Boolean = (evictAllLocalMeshes && app.linkpoint.core.scene.LocalMeshRegistry.isLocalMeshId(assetId)) || assetId in evictedMeshIds
            fun matchesEvictedMeshString(assetIdStr: String?): Boolean {
                if (assetIdStr == null) return false
                if (assetIdStr in evictedStrings) return true
                if (!evictAllLocalMeshes) return false
                val parsed = runCatching { UUID.fromString(assetIdStr) }.getOrNull() ?: return false
                return app.linkpoint.core.scene.LocalMeshRegistry.isLocalMeshId(parsed)
            }
            var anyDrawnRemoved = false
            val it = drawn.entries.iterator()
            while (it.hasNext()) {
                val entry = it.next()
                val d = entry.value
                if (matchesEvictedMeshString(d.meshAssetId)) {
                    ownedDrawnGeometryTracker.onRemove(d)
                    d.destroy()
                    it.remove()
                    dynamicDrawnIndex.remove(entry.key)
                    readyAttachmentsVersion++
                    anyDrawnRemoved = true
                }
            }
            val evictedStatic = meshCache.evictMatching { matchesEvictedMesh(it.assetId) }
            val evictedRigged = riggedMeshCache.evictMatching { matchesEvictedMesh(it.assetId) }
            if (anyDrawnRemoved || evictedStatic > 0 || evictedRigged > 0) {
                val activeBuffers = collectActiveMeshBuffers()
                val _ = meshCache.sweepPending(activeBuffers) { it.destroy() }
                val _ = riggedMeshCache.sweepPending(activeBuffers) { it.destroy() }
                retainedDrawCache.invalidate()
                forceSync = true
            }
        }
        val request = pendingGpuCacheFlush.consume() ?: return
        if (request.flushTextures) {
            predictivePreloadCoordinator.clearWarmQueue()
            textures?.flushCachedTextures()
            splitSpecularGpuCache.clear()
            envPasses?.resetTerrainPbrCaches()
        }
        if (request.flushMedia) {
            textures?.clearMediaTextures()
        }
        if (request.flushGeometry) {
            hudPass?.clearMembers()
            val it = drawn.entries.iterator()
            while (it.hasNext()) {
                val entry = it.next()
                val d = entry.value
                if (d.geometryKind == "LLMesh" || d.geometryKind == "Sculpt") {
                    ownedDrawnGeometryTracker.onRemove(d)
                    d.destroy()
                    it.remove()
                    dynamicDrawnIndex.remove(entry.key)
                    readyAttachmentsVersion++
                }
            }
            meshCache.evictAll()
            riggedMeshCache.evictAll()
            sculptCache.evictAll()
            val activeBuffers = collectActiveMeshBuffers()
            meshCache.sweepPending(activeBuffers) { it.destroy() }
            riggedMeshCache.sweepPending(activeBuffers) { it.destroy() }
            sculptCache.sweepPending(activeBuffers) { it.destroy() }
            pickingSupport.clearSculptFaceCache()
        }
        retainedDrawCache.invalidate()
        forceSync = true
    }

    private fun evictInactiveCachesOnRegionChange() {
        runGlesRegionChangeCacheEviction(
            trimAndSweepGeometry = {
                val activeBuffers = collectActiveMeshBuffers()
                primCache.trim(aggressive = true, activeFaces = activeBuffers)
                foliageCache.trim(aggressive = true, activeFaces = activeBuffers)
                meshCache.trim(aggressive = true, activeFaces = activeBuffers)
                riggedMeshCache.trim(aggressive = true, activeFaces = activeBuffers)
                sculptCache.trim(aggressive = true, activeFaces = activeBuffers)
                primCache.sweepPending(activeBuffers) { it.destroy() }
                foliageCache.sweepPending(activeBuffers) { it.destroy() }
                meshCache.sweepPending(activeBuffers) { it.destroy() }
                riggedMeshCache.sweepPending(activeBuffers) { it.destroy() }
                sculptCache.sweepPending(activeBuffers) { it.destroy() }
            },
            clearSculptFaceCache = { pickingSupport.clearSculptFaceCache() },
            evictInactiveTextures = { textures?.evictInactiveOnRegionChange() },
            clearSplitSpecularCache = { splitSpecularGpuCache.clear() },
            releaseParticleBuffers = { envPasses?.releaseParticleBuffers() },
            releaseWeatherBuffers = { envPasses?.releaseWeatherBuffers() },
            releaseGeometryScratchBuffers = { GlesGeometryBuilder.releaseScratchBuffers() },
        )
    }

    private fun collectActiveMeshBuffers(): Set<GlesMeshBuffer> {
        val active: MutableSet<GlesMeshBuffer> = Collections.newSetFromMap(IdentityHashMap())
        for (d in drawn.values) {
            active.addAll(d.faces)
        }
        waterPrimRenderer.collectActiveMeshBuffers(active)
        return active
    }

    private fun collectActiveTextureIds(): Set<UUID> {
        val active = HashSet<UUID>(drawn.size * 2)
        for (d in drawn.values) {
            for (id in d.appliedTextureIds) if (id != null) active += id
            for (id in d.appliedNormalIds) if (id != null) active += id
            for (id in d.appliedMrIds) if (id != null) active += id
            for (id in d.appliedEmissiveIds) if (id != null) active += id
            for (id in d.appliedOcclusionIds) if (id != null) active += id
            for (id in d.appliedSpecularIds) if (id != null) active += id
            for (id in d.appliedSpecularColorIds) if (id != null) active += id
        }
        envPasses?.collectActiveTextures(active)
        hudPass?.collectActiveTextures(active)
        for (i in 0 until particleBatches.batchCount) {
            active += particleBatches.textureIdAt(i)
        }
        collectActiveGlesProjectorTextures(activeProjectors, active)
        return active
    }

    private fun touchIfUnbound(
        tex: GlesTextureCache,
        previous: UUID?,
        next: UUID?,
    ) {
        if (previous != null && previous != next) {
            tex.touch(previous)
        }
    }

    private fun touchDrawnTextures(d: GlesDrawnObject) {
        val tex = textures ?: return
        for (id in d.appliedTextureIds) if (id != null) tex.touch(id)
        for (id in d.appliedNormalIds) if (id != null) tex.touch(id)
        for (id in d.appliedMrIds) if (id != null) tex.touch(id)
        for (id in d.appliedEmissiveIds) if (id != null) tex.touch(id)
        for (id in d.appliedOcclusionIds) if (id != null) tex.touch(id)
        for (id in d.appliedSpecularIds) if (id != null) tex.touch(id)
        for (id in d.appliedSpecularColorIds) if (id != null) tex.touch(id)
    }

    private fun reclaimRetiredGeometry() {
        if (primCache.pendingRetirementCount == 0 &&
            foliageCache.pendingRetirementCount == 0 &&
            meshCache.pendingRetirementCount == 0 &&
            riggedMeshCache.pendingRetirementCount == 0 &&
            sculptCache.pendingRetirementCount == 0
        ) {
            return
        }
        val activeBuffers = collectActiveMeshBuffers()
        primCache.sweepPending(activeBuffers) { it.destroy() }
        foliageCache.sweepPending(activeBuffers) { it.destroy() }
        meshCache.sweepPending(activeBuffers) { it.destroy() }
        riggedMeshCache.sweepPending(activeBuffers) { it.destroy() }
        sculptCache.sweepPending(activeBuffers) { it.destroy() }
    }

    override fun destroy() {
        if (destroyed) return
        destroyed = true
        _studioLightThermalCapActive.value = false
        cubemapCapture.onLifecycleStoppedOrDestroyed()
        trimDispatcher.cancel()
        stop()
        frameMetricsBridge.destroy()
        pssSampler.destroy()
        if (sharedPool.textureStreamer.onTexturePooled === sharedTexturePooledListener) {
            sharedPool.textureStreamer.onTexturePooled = null
        }
        predictivePreloadCoordinator.clearWarmQueue()
        categoryBeaconCollector.clear()
        pickingSupport.clearSculptFaceCache()
        viewportPicker.shutdown()
        bgPrepWorker.shutdown()
        performanceHintController.close()
        surfaceScaleState.reset()
        attachedSurface?.holder?.removeCallback(this)
        attachedSurface = null
        clearGlesActiveProjectors(activeProjectors, projectorUniformBuffers)

        if (glContext.makeCurrentOffscreen() || glContext.makeCurrentWindow()) {
            gpuTimerRing.releaseQueries(contextValid = true)
            pendingTextureIndex.clear()
            for (d in drawn.values) d.destroy()
            drawn.clear()
            ownedDrawnGeometryTracker.clear()
            frameCounters.reset()
            lastPostPassTelemetry.reset()
            dynamicDrawnIndex.clear()
            readyAttachmentsVersion++
            retainedDrawCache.clear()
            particleBatches.clear()
            primCache.destroyAll { it.destroy() }
            foliageCache.destroyAll { it.destroy() }
            meshCache.destroyAll { it.destroy() }
            riggedMeshCache.destroyAll { it.destroy() }
            sculptCache.destroyAll { it.destroy() }
            waterPrimRenderer.destroy()
            parcelOverlayRenderer.destroy()
            physicsOverlayRenderer.destroy()
            hudPass?.destroy()
            hudPass = null
            postBloomPass?.destroy()
            postBloomPass = null
            waterReflectionPass?.destroy()
            waterReflectionPass = null
            localProbeCapturePass?.destroy()
            localProbeCapturePass = null
            planarMirrorPass?.destroy()
            planarMirrorPass = null
            activeLocalProbeTexId = 0
            activeLocalProbeUniforms = null
            localProbeCrossFade.reset()
            textures?.collectActiveTextureIds = null
            textures?.onBeforeDestroyTexture = null
            textures?.onAssetTextureUploaded = null
            legacyBumpCache.onBeforeDestroyTexture = null
            splitSpecularGpuCache.onBeforeDestroyTexture = null
            envPasses?.destroy()
            envPasses = null
            skyIblManager?.destroy()
            skyIblManager = null
            lastAppliedDynamicSkyIbl = null
            enclosingLocalProbeObj = null
            localProbeAmbiance.reset()
            textures?.destroy()
            textures = null
            legacyBumpCache.destroy()
            splitSpecularGpuCache.destroy()
            uniformBuffers.destroy()
            shaders?.destroy()
            shaders = null
        } else {
            releaseGlBackedStateWithoutContext()
        }
        avatarRevealCoordinator.clear()
        pendingRiggedAttachmentOwners.clear()
        waterPrimSyncCache.clear()
        particleStepCoordinator.clear()
        avatarTracker.clear()
        ownerTransformCache.clear()
        lastMaterialCompletionVersion = -1L
        lastLegacyMaterialCompletionVersion = -1L
        lastBomMaterialVersion = -1L
        lastSplitSpecularReadyGeneration = -1L
        GlesGeometryBuilder.releaseScratchBuffers()
        glContext.destroy()
    }

    private fun createTouchController(): ViewportTouchController {
        val viewConfig = ViewConfiguration.get(context)
        val touchSlop = viewConfig.scaledTouchSlop.toFloat().coerceAtLeast(16f)
        val doubleTapSlop = viewConfig.scaledDoubleTapSlop.toFloat().coerceAtLeast(touchSlop * 2f)
        return ViewportTouchController(
            cameraRig = cameraRig,
            touchSlopPx = touchSlop,
            tapMaxDurationMs = ViewportTapDetector.DEFAULT_TAP_MAX_DURATION_MS,
            doubleTapTimeoutMs = ViewConfiguration.getDoubleTapTimeout().toLong().coerceAtLeast(150L),
            doubleTapSlopPx = doubleTapSlop,
            isHudEditActive = hudControls::isHudEditActive,
            onHudPinch = hudControls::onHudPinch,
            onHudPan = hudControls::onHudPan,
            onHudGrabDown = hudControls::onHudGrabDown,
            onHudGrabMove = hudControls::onHudGrabMove,
            onHudGrabUp = hudControls::onHudGrabUp,
            onHudGrabCancel = hudControls::onHudGrabCancel,
            onGizmoGrabDown = { _, x, y, toolType -> gizmoController.onGizmoGrabDown(x, y, toolType) },
            onGizmoGrabMove = { _, x, y -> gizmoController.onGizmoGrabMove(x, y) },
            onGizmoGrabUp = { _, x, y -> gizmoController.onGizmoGrabUp(x, y) },
            onGizmoGrabCancel = gizmoController::onGizmoGrabCancel,
            onWorldGrabHold = worldTouchGrab::onWorldGrabHold,
            onWorldGrabMove = worldTouchGrab::onWorldGrabMove,
            onWorldGrabUp = worldTouchGrab::onWorldGrabUp,
            onWorldGrabCancel = worldTouchGrab::onWorldGrabCancel,
            isHapticsEnabled = { hapticsEnabled },
            isDoubleTapEnabled = { doubleTapLandEnabled && !diagnosticPickMode },
            onFallbackTap = { view, x, y -> val _ = dispatchViewportTap(view, x, y) },
            onFallbackDoubleTap = { view, x, y -> val _ = dispatchViewportDoubleTap(view, x, y) },
            onStylusPrimaryButton = { view, x, y ->
                viewportPicker.dispatchStylusContextPick(view, x, y) { hit ->
                    (onStylusContextMenu ?: onWorldPick)?.invoke(hit)
                }
            },
            onSecondaryClick = { view, x, y ->
                val _ = viewportPicker.dispatchSecondaryPick(view, x, y)
            },
            onAltPrimaryFocusDown = { view, x, y ->
                viewportPicker.dispatchAltFocusPick(view, x, y)
            },
            isHudLoupeModeEnabled = { hudLoupeModeEnabled },
            canStartHudLoupeAt = { view, x, y ->
                onHudLoupeStart != null && hudControls.canStartHudLoupeAt(view, x, y)
            },
            onHudLoupeStart = { _, x, y -> onHudLoupeStart?.invoke(x, y) == true },
            onHudLoupeMove = { _, x, y -> onHudLoupeMove?.invoke(x, y) },
            onHudLoupeCommit = { _, x, y -> onHudLoupeCommit?.invoke(x, y) },
            onHudLoupeCancel = { onHudLoupeCancel?.invoke() },
        )
    }

    private companion object {
        const val CAMERA_NEAR = 0.1f
        const val CAMERA_FAR = 1000f
        const val MAX_CREATE_PER_SYNC = 24
        const val AVATAR_ATTACHMENT_MIN_RADIUS = 0.85f
        const val BACKGROUND_WARMUP_INTERVAL_NS = 500_000_000L
        const val HUD_SCALE_MIN = 0.4f
        const val HUD_SCALE_MAX = 2.5f
        const val HUD_OFFSET_MAX = 1.5f
        const val MAX_PREDICTIVE_WARM_QUEUE = 128
        const val PREDICTIVE_PRELOAD_SCHEDULE_INTERVAL_NS = 100_000_000L
        const val MAX_PRIM_CACHE_ENTRIES = BoundedGpuGeometryCache.DEFAULT_MAX_PRIM_ENTRIES
        const val MAX_PRIM_CACHE_BYTES = BoundedGpuGeometryCache.DEFAULT_MAX_PRIM_BYTES
        const val MAX_MESH_CACHE_ENTRIES = BoundedGpuGeometryCache.DEFAULT_MAX_MESH_ENTRIES
        const val MAX_MESH_CACHE_BYTES = BoundedGpuGeometryCache.DEFAULT_MAX_MESH_BYTES
        const val MAX_SCULPT_CACHE_ENTRIES = BoundedGpuGeometryCache.DEFAULT_MAX_SCULPT_ENTRIES
        const val MAX_SCULPT_CACHE_BYTES = BoundedGpuGeometryCache.DEFAULT_MAX_SCULPT_BYTES
        const val WEATHER_SHELTER_CHECK_INTERVAL_NS = 350_000_000L
    }
}

const val SHADER_TIME_WRAP_SECONDS: Float = 3600f

/**
 * Wraps monotonic [elapsedSeconds] into `[0f, periodSeconds)` for GPU shader `uTime` uniforms so
 * trigonometric and texture-scroll phases stay within high-precision float range across multi-hour
 * sessions (and avoid FP16 overflow on `mediump`-only ES 2.0 GPUs).
 */
fun wrapGlesShaderTime(
    elapsedSeconds: Float,
    periodSeconds: Float = SHADER_TIME_WRAP_SECONDS,
): Float {
    if (!elapsedSeconds.isFinite() || !periodSeconds.isFinite() || periodSeconds <= 0f) return 0f
    val wrapped = elapsedSeconds % periodSeconds
    return if (wrapped < 0f) wrapped + periodSeconds else wrapped
}

/**
 * Pure-Kotlin helper deriving the effective [RenderDebugFilter] when [isolateSelfOnly] is enabled
 * and no explicit debug isolation (`isolatedLocalId`) is active.
 */
fun resolveEffectiveGlesRenderFilter(
    baseFilter: RenderDebugFilter,
    isolateSelfOnly: Boolean,
    ownLocalId: Long?,
): RenderDebugFilter = if (isolateSelfOnly && ownLocalId != null && baseFilter.isolatedLocalId == null) {
    baseFilter.copy(
        isolatedLocalId = ownLocalId,
        showSky = false,
        showWater = false,
        showTerrain = false,
    )
} else {
    baseFilter
}

/**
 * Resolved GLES post-process grading state combining the primary (active or bypassed) grade with
 * optional single-pass live split-wipe comparison state (left-side reference grade and clamped
 * vertical split seam ratio).
 */
data class GlesResolvedCinematicGrade(
    val activeGrade: ResolvedCinematicGrade,
    val referenceGrade: ResolvedCinematicGrade? = null,
    val splitWipeEnabled: Boolean = false,
    val splitRatio: Float = CinematicLook.DEFAULT_SPLIT_WIPE_RATIO,
)

/**
 * Pure-Kotlin helper resolving the active GLES post-process [GlesResolvedCinematicGrade] while
 * honoring press-and-hold [CinematicLookComparisonState.bypassActive] and live single-pass
 * [CinematicLookComparisonState.splitWipeEnabled] against the pinned reference look (or neutral
 * [CinematicLookSettings.DEFAULT]).
 */
fun resolveEffectiveGlesCinematicGrade(
    look: CinematicLookSettings,
    comparison: CinematicLookComparisonState,
    liveSplitWipeAllowed: Boolean = true,
    sky: Sky? = null,
): GlesResolvedCinematicGrade {
    val resolveGrade: (CinematicLookSettings) -> ResolvedCinematicGrade = { settings ->
        if (sky != null) {
            CinematicLook.resolveForSky(settings, sky)
        } else {
            CinematicLook.resolve(settings)
        }
    }
    val safeComparison = comparison.sanitized()
    if (safeComparison.bypassActive) {
        val refLook = safeComparison.referenceLook ?: CinematicLookSettings.DEFAULT
        return GlesResolvedCinematicGrade(
            activeGrade = resolveGrade(refLook),
            referenceGrade = null,
            splitWipeEnabled = false,
            splitRatio = safeComparison.splitRatio,
        )
    }
    val activeGrade = resolveGrade(look)
    if (liveSplitWipeAllowed && safeComparison.splitWipeEnabled) {
        val refLook = safeComparison.referenceLook ?: CinematicLookSettings.DEFAULT
        return GlesResolvedCinematicGrade(
            activeGrade = activeGrade,
            referenceGrade = resolveGrade(refLook),
            splitWipeEnabled = true,
            splitRatio = safeComparison.splitRatio,
        )
    }
    return GlesResolvedCinematicGrade(
        activeGrade = activeGrade,
        referenceGrade = null,
        splitWipeEnabled = false,
        splitRatio = safeComparison.splitRatio,
    )
}

/**
 * Pure-Kotlin color-space policy for ES 3.0 offscreen reflection captures (`localProbeCapturePass`
 * and `planarMirrorPass`). Both `uLocalProbeMap` and `uMirrorMap` are sampled directly as linear
 * radiance in `litFragmentShader` before the main pass runs ACES tone mapping and sRGB encoding,
 * so offscreen probe and mirror targets must always render in linear radiance space across both
 * HDR post-composite and SDR fallback modes.
 */
internal data class GlesOffscreenReflectionCaptureColorSpace(
    val wantHdrColorTarget: Boolean,
    val directToneMap: Boolean,
    val linearOutput: Boolean,
    val toneMapEnabled: Float,
)

/**
 * Resolves offscreen capture color-space flags for local reflection probes and planar mirrors.
 * Always returns linear radiance capture (`wantHdrColorTarget = true`, `directToneMap = false`,
 * `linearOutput = true`, `toneMapEnabled = 0f`) even when [sceneLinearOutput] is false (SDR
 * fallback mode), preventing double ACES tone mapping and double sRGB encoding.
 */
internal fun resolveGlesOffscreenReflectionCaptureColorSpace(
    sceneLinearOutput: Boolean,
): GlesOffscreenReflectionCaptureColorSpace {
    val mode = GlesReflectionCaptureColorPolicy.resolveCaptureOutputMode(
        mainSceneDirectToneMap = !sceneLinearOutput,
    )
    return GlesOffscreenReflectionCaptureColorSpace(
        wantHdrColorTarget = mode.wantHdrColorTarget,
        directToneMap = mode.directToneMap,
        linearOutput = mode.linearOutput,
        toneMapEnabled = mode.toneMapEnabled,
    )
}

/**
 * Pure-Kotlin helper resolving `glClearColor` RGB for the active [StudioBackdropMode].
 * When [linearOutput] is true (ES 3.0 linear HDR offscreen `sceneFbo`), decodes the sRGB clear
 * color to linear so `POST_BLOOM` encodes it to display sRGB once during final composite.
 */
fun resolveGlesClearColor(
    backdrop: StudioBackdropMode,
    skyRgb: FloatArray,
    linearOutput: Boolean = false,
): FloatArray {
    val srgb =
        if (backdrop.overridesWorldSky) {
            floatArrayOf(backdrop.clearR, backdrop.clearG, backdrop.clearB)
        } else {
            skyRgb
        }
    if (!linearOutput) return srgb
    return floatArrayOf(
        DynamicSH.srgbToLinear(srgb[0].toDouble().coerceAtLeast(0.0)).toFloat(),
        DynamicSH.srgbToLinear(srgb[1].toDouble().coerceAtLeast(0.0)).toFloat(),
        DynamicSH.srgbToLinear(srgb[2].toDouble().coerceAtLeast(0.0)).toFloat(),
    )
}

/** Pure-Kotlin helper brightening sun directional light during storm lightning flashes. */
fun modulateSunLightForLightning(
    baseLightRgb: FloatArray,
    lightningFlashIntensity: Float,
    outRgb: FloatArray = FloatArray(3),
): FloatArray {
    val scale = (1f + lightningFlashIntensity.coerceAtLeast(0f) * 2.4f).coerceAtMost(3.4f)
    outRgb[0] = (baseLightRgb[0] * scale).coerceAtMost(3.5f)
    outRgb[1] = (baseLightRgb[1] * scale).coerceAtMost(3.5f)
    outRgb[2] = (baseLightRgb[2] * scale).coerceAtMost(3.5f)
    return outRgb
}

/**
 * Tracks the subset of drawn OpenGL ES objects that require per-frame dynamic updates
 * (avatars, body attachments, rigged Animesh, and flexible prims) so
 * [GlesWorldRenderer.GlesDynamicGeometryStepper] avoids scanning static world prims on every 60 Hz frame.
 */
internal class GlesDynamicDrawnIndex {
    val animatedDrawnIds = HashSet<Long>()
    val flexDrawnIds = HashSet<Long>()

    fun register(
        o: SimObject,
        d: GlesDrawnObject,
    ) {
        val id = o.localId
        if (o.isAvatar ||
            (d.isBodyAttachment && d.ownerAvatarLocalId != null) ||
            (d.isAnimesh && d.riggedSkin != null)
        ) {
            animatedDrawnIds += id
        } else {
            animatedDrawnIds.remove(id)
        }
        if (d.baseFlexMesh != null && o.flexible != null) {
            flexDrawnIds += id
        } else {
            flexDrawnIds.remove(id)
        }
    }

    fun remove(localId: Long) {
        animatedDrawnIds.remove(localId)
        flexDrawnIds.remove(localId)
    }

    fun clear() {
        animatedDrawnIds.clear()
        flexDrawnIds.clear()
    }
}

/**
 * Returns `null` when every uploaded face is GPU-skinned (all entries `null`), or retains the
 * sparse per-face list containing only non-GPU-skinned [MeshFace]s for per-frame CPU skinning.
 */
internal fun selectGlesCpuSkinningFaces(uploadedCpuFaces: List<MeshFace?>): List<MeshFace?>? = if (uploadedCpuFaces.any { it != null }) uploadedCpuFaces else null

/**
 * Updates bone palettes or CPU-skinned vertices in place for a rigged [GlesDrawnObject].
 *
 * Returns `true` only when a backing `FloatArray` (or `faceBoneScratch` array) reference changed
 * (first allocation or size growth), indicating that cached [GlesDrawItem.boneMatrices] pointers
 * must be rebuilt. Steady-state in-place updates return `false`.
 */
internal fun computeGlesInitialPosedHalfExtents(
    jointBounds: MeshSkinner.JointBounds?,
    skin: LlMesh.MeshSkin,
    pose: AvatarPose,
    flattenBonePalette: (LlMesh.MeshSkin, AvatarPose) -> FloatArray,
    boundsScratch: FloatArray = FloatArray(MeshSkinner.POSED_BOUNDS_SCRATCH_SIZE),
    fallback: Vec3 = Vec3(0.5f, 0.5f, 0.5f),
    margin: Float = MeshSkinner.DEFAULT_POSED_BOUNDS_MARGIN,
    onPosedBoundsEvaluated: ((cx: Float, cy: Float, cz: Float, hx: Float, hy: Float, hz: Float) -> Unit)? = null,
): Vec3 {
    if (jointBounds == null) return fallback
    val flat = flattenBonePalette(skin, pose)
    if (!MeshSkinner.evaluatePosedBounds(jointBounds, flat, boundsScratch, margin = margin)) {
        return fallback
    }
    val cx = boundsScratch[0]
    val cy = boundsScratch[1]
    val cz = boundsScratch[2]
    val bx = boundsScratch[3]
    val by = boundsScratch[4]
    val bz = boundsScratch[5]
    val hx = abs(cx) + abs(bx)
    val hy = abs(cy) + abs(by)
    val hz = abs(cz) + abs(bz)
    if (!hx.isFinite() || !hy.isFinite() || !hz.isFinite()) {
        return fallback
    }
    onPosedBoundsEvaluated?.invoke(cx, cy, cz, bx, by, bz)
    return Vec3(hx, hy, hz)
}

internal fun updateGlesPosedBoundsFromPalette(
    d: GlesDrawnObject,
    flatPalette: FloatArray,
    boundsScratch: FloatArray,
    margin: Float = MeshSkinner.DEFAULT_POSED_BOUNDS_MARGIN,
    jointBounds: MeshSkinner.JointBounds? = d.jointBounds,
): Boolean {
    val jb = jointBounds ?: return false
    if (!MeshSkinner.evaluatePosedBounds(jb, flatPalette, boundsScratch, margin = margin)) {
        return false
    }
    val cx = boundsScratch[0]
    val cy = boundsScratch[1]
    val cz = boundsScratch[2]
    val bx = boundsScratch[3]
    val by = boundsScratch[4]
    val bz = boundsScratch[5]
    val hx = abs(cx) + abs(bx)
    val hy = abs(cy) + abs(by)
    val hz = abs(cz) + abs(bz)
    if (!hx.isFinite() || !hy.isFinite() || !hz.isFinite()) {
        return false
    }
    if (cx.isFinite() && cy.isFinite() && cz.isFinite()) {
        d.localPosedCenter[0] = cx
        d.localPosedCenter[1] = cy
        d.localPosedCenter[2] = cz
        d.hasLocalPosedCenter = true
    }
    if (d.isAnimesh) {
        d.posedCullRadius = SharedAvatarPoseCoordinator.conservativeBoundingSphereRadius(cx, cy, cz, bx, by, bz)
    }
    if (abs(d.localHalfExtents.x - hx) <= 1e-4f &&
        abs(d.localHalfExtents.y - hy) <= 1e-4f &&
        abs(d.localHalfExtents.z - hz) <= 1e-4f
    ) {
        return false
    }
    d.localHalfExtents = Vec3(hx, hy, hz)
    d.worldHalfExtents = Vec3(
        maxOf(0.04f, abs(d.appliedScale.x) * hx),
        maxOf(0.04f, abs(d.appliedScale.y) * hy),
        maxOf(0.04f, abs(d.appliedScale.z) * hz),
    )
    return true
}

internal fun computeGlesTextureTargetDimension(
    d: GlesDrawnObject,
    distMeters: Float,
    maxDimension: Int,
    discardBoost: Int,
    isAvatarOrAttachment: Boolean,
): Int {
    val radMeters = d.worldHalfExtents.length().coerceAtLeast(0.5f)
    return J2kHeader.recommendedTargetDimension(
        distanceMeters = distMeters,
        boundingRadiusMeters = radMeters,
        maxDimension = maxDimension,
        discardBoost = discardBoost,
        isAvatarOrAttachment = isAvatarOrAttachment,
    )
}

internal fun updateGlesRiggedPoseInPlace(
    d: GlesDrawnObject,
    skin: LlMesh.MeshSkin,
    pose: AvatarPose,
    rawFaces: List<MeshFace?>?,
    flattenBonePalette: (LlMesh.MeshSkin, AvatarPose, FloatArray?) -> FloatArray,
    updateStaticVertices: (GlesMeshBuffer, MeshFace) -> Unit,
): Boolean = updateGlesRiggedPoseInPlace(
    d = d,
    skin = skin,
    pose = pose,
    rawFaces = rawFaces,
    flattenBonePalette = flattenBonePalette,
    boundsScratch = null,
    updateStaticVertices = updateStaticVertices,
)

internal fun updateGlesRiggedPoseInPlace(
    d: GlesDrawnObject,
    skin: LlMesh.MeshSkin,
    pose: AvatarPose,
    rawFaces: List<MeshFace?>?,
    flattenBonePalette: (LlMesh.MeshSkin, AvatarPose, FloatArray?) -> FloatArray,
    boundsScratch: FloatArray?,
    updateStaticVertices: (GlesMeshBuffer, MeshFace) -> Unit,
    cpuSkinScratch: MeshSkinner.CpuSkinScratch? = null,
    updateStaticVerticesRaw: GlesWorldRenderer.GlesDynamicGeometryStepper.FlexiVertexUploader? = null,
): Boolean {
    fun skinAndUploadCpuFace(buffer: GlesMeshBuffer, rawFace: MeshFace, flatPal: FloatArray) {
        if (cpuSkinScratch != null && updateStaticVerticesRaw != null) {
            val written = MeshSkinner.skinFaceInto(rawFace, skin, pose, flatPal, cpuSkinScratch)
            if (written > 0) {
                updateStaticVerticesRaw.upload(
                    buffer,
                    written,
                    cpuSkinScratch.positions,
                    cpuSkinScratch.normals,
                    rawFace.uvs,
                    cpuSkinScratch.boundsMinMax,
                )
            }
            return
        }
        val n = rawFace.vertexCount
        val outPos = FloatArray(n * 3)
        val outNrm = FloatArray(n * 3)
        val _ = MeshSkinner.skinFaceInto(rawFace, skin, pose, flatPal, outPos, outNrm, cpuSkinScratch)
        updateStaticVertices(
            buffer,
            MeshFace(
                rawFace.faceIndex,
                outPos,
                outNrm,
                rawFace.uvs,
                rawFace.indices,
                rawFace.skinJoints,
                rawFace.skinWeights,
            ),
        )
    }

    val meshJoints = d.meshActiveJoints
    if (meshJoints != null) {
        val flatPal = flattenBonePalette(skin, pose, d.fullBoneScratch)
        d.fullBoneScratch = flatPal
        if (d.jointBounds != null) {
            val _ = updateGlesPosedBoundsFromPalette(
                d = d,
                flatPalette = flatPal,
                boundsScratch = boundsScratch ?: FloatArray(MeshSkinner.POSED_BOUNDS_SCRATCH_SIZE),
            )
        }
        val prevBoneScratch = d.boneScratch
        val nextBoneScratch = MeshSkinner.flattenCompactedPalette(flatPal, meshJoints, prevBoneScratch)
        d.boneScratch = nextBoneScratch
        return nextBoneScratch !== prevBoneScratch
    }
    val faceJoints = d.faceActiveJoints
    if (faceJoints != null) {
        val prevBoneScratch = d.boneScratch
        val flatPal = flattenBonePalette(skin, pose, prevBoneScratch)
        d.boneScratch = flatPal
        var refChanged = flatPal !== prevBoneScratch
        if (d.jointBounds != null) {
            val _ = updateGlesPosedBoundsFromPalette(
                d = d,
                flatPalette = flatPal,
                boundsScratch = boundsScratch ?: FloatArray(MeshSkinner.POSED_BOUNDS_SCRATCH_SIZE),
            )
        }
        val prevFaceScratch = d.faceBoneScratch
        val scratch =
            prevFaceScratch?.takeIf { it.size == d.faces.size }
                ?: arrayOfNulls<FloatArray?>(d.faces.size).also {
                    d.faceBoneScratch = it
                    refChanged = true
                }
        for (i in d.faces.indices) {
            val active = faceJoints.getOrNull(i)
            if (active != null && d.faces[i].isRigged) {
                val prevFaceArr = scratch[i]
                val nextFaceArr = MeshSkinner.flattenCompactedPalette(flatPal, active, prevFaceArr)
                scratch[i] = nextFaceArr
                if (nextFaceArr !== prevFaceArr) {
                    refChanged = true
                }
            } else if (rawFaces != null) {
                val rawFace =
                    rawFaces.getOrNull(i)?.takeIf { it.faceIndex == d.faces[i].faceIndex }
                        ?: rawFaces.firstOrNull { it != null && it.faceIndex == d.faces[i].faceIndex }
                        ?: rawFaces.getOrNull(i)
                if (rawFace != null) {
                    skinAndUploadCpuFace(d.faces[i], rawFace, flatPal)
                }
            }
        }
        return refChanged
    }
    if (d.isGpuSkinned) {
        val prevBoneScratch = d.boneScratch
        val flatPal = flattenBonePalette(skin, pose, prevBoneScratch)
        d.boneScratch = flatPal
        if (d.jointBounds != null) {
            val _ = updateGlesPosedBoundsFromPalette(
                d = d,
                flatPalette = flatPal,
                boundsScratch = boundsScratch ?: FloatArray(MeshSkinner.POSED_BOUNDS_SCRATCH_SIZE),
            )
        }
        return flatPal !== prevBoneScratch
    }
    if (d.jointBounds == null && rawFaces == null) return false
    val flatPal = flattenBonePalette(skin, pose, d.boneScratch)
    d.boneScratch = flatPal
    if (d.jointBounds != null) {
        val _ = updateGlesPosedBoundsFromPalette(
            d = d,
            flatPalette = flatPal,
            boundsScratch = boundsScratch ?: FloatArray(MeshSkinner.POSED_BOUNDS_SCRATCH_SIZE),
        )
    }
    if (rawFaces == null) return false
    for (i in d.faces.indices) {
        val rawFace = rawFaces.getOrNull(i) ?: continue
        skinAndUploadCpuFace(d.faces[i], rawFace, flatPal)
    }
    return false
}

/**
 * Resolves live silhouette shader uniforms `[lightweightFlag, pulsePhase, revealWorldZ]` into
 * [outParams] (length >= 3) from [liveSnapshot] while the avatar is `LOADING` or `REVEALING`,
 * falling back to the baked fields on [item] otherwise.
 *
 * Reading live uniforms from [SharedAvatarRevealCoordinator.snapshotFor] decouples per-frame
 * pulse and vertical feet-to-head reveal sweep animation from [RetainedGlesDrawCache] rebuilds.
 */
internal fun <T> resolveLiveGlesSilhouetteUniforms(
    item: GlesDrawItem<T>,
    liveSnapshot: app.linkpoint.viewer.world.shared.AvatarRevealSnapshot,
    outParams: FloatArray,
) {
    if (liveSnapshot.showSilhouette) {
        outParams[0] = if (liveSnapshot.useLightweightFallback) 1f else 0f
        outParams[1] = liveSnapshot.pulsePhase
        outParams[2] = liveSnapshot.revealWorldZ
    } else {
        outParams[0] = if (item.silhouetteLightweight) 1f else 0f
        outParams[1] = item.silhouettePulsePhase
        outParams[2] = item.silhouetteRevealHeight
    }
}

/**
 * Pure-Kotlin helper deciding whether [RetainedGlesDrawCache] should be invalidated before drawing
 * a frame based on whether an incremental texture-binding update encountered a structural change
 * (avatar loading silhouette reveal, fully transparent face hide, or debug highlight transition) or
 * whether new PBR / legacy materials arrived, rather than invalidating on every texture upload.
 */
internal fun shouldInvalidateDrawCacheForTextures(
    textureUpdateRequiresRebuild: Boolean,
    hasPendingDrawTextures: Boolean,
    materialVersion: Long,
    lastMaterialVersion: Long,
    legacyMaterialVersion: Long = 0L,
    lastLegacyMaterialVersion: Long = 0L,
): Boolean = textureUpdateRequiresRebuild ||
    (hasPendingDrawTextures && materialVersion != lastMaterialVersion) ||
    legacyMaterialVersion != lastLegacyMaterialVersion

/**
 * Resolve the OpenGL ES surface render scale factor from [RenderTierPolicy], Battery Saver,
 * thermal throttling, and Picture-in-Picture state, returning `1.0f` on [DeviceTier.STANDARD]
 * and [DeviceTier.HIGH_END] when no power, thermal, or PiP cap is active.
 */
internal fun resolveGlesSurfaceScale(
    deviceTier: DeviceTier,
    batterySaverEnabled: Boolean = false,
    pictureInPictureMode: Boolean = false,
    thermalTier: ThermalHeadroomTier = ThermalHeadroomTier.NORMAL,
): Float {
    val policy = RenderTierPolicy.forTier(deviceTier)
    val modeCap = when {
        pictureInPictureMode -> WorldRenderOptimization.PIP_MAX_RES_SCALE

        batterySaverEnabled || thermalTier == ThermalHeadroomTier.THROTTLED ->
            WorldRenderOptimization.THERMAL_PROTECT_MAX_RES_SCALE

        else -> policy.dynamicResMaxScale
    }
    return minOf(policy.dynamicResMaxScale, modeCap)
}

/**
 * Compute scaled pixel dimensions for `SurfaceHolder.setFixedSize` clamped to at least 1x1 px.
 */
internal fun resolveGlesScaledSurfaceSize(
    nativeWidth: Int,
    nativeHeight: Int,
    scale: Float,
): Pair<Int, Int> {
    val clampedScale = scale.coerceIn(0.50f, 1.0f)
    val scaledW = (nativeWidth.coerceAtLeast(1) * clampedScale).roundToInt().coerceAtLeast(1)
    val scaledH = (nativeHeight.coerceAtLeast(1) * clampedScale).roundToInt().coerceAtLeast(1)
    return scaledW to scaledH
}

/**
 * Pure-Kotlin gate deciding whether [GlesWorldRenderer] should allocate an offscreen scaled
 * `sceneFbo` and blit to default framebuffer `0`.
 *
 * [DeviceTier.CONSTRAINED] devices already disallow optional post-processing and scale directly
 * through `SurfaceHolder.setFixedSize`, so bypassing offscreen `sceneFbo` avoids VRAM allocation
 * and per-frame full-screen blits while preserving offscreen scaling on [DeviceTier.STANDARD] and
 * [DeviceTier.HIGH_END].
 */
internal fun shouldUseGlesOffscreenScaledScene(
    isEs3: Boolean,
    fboBroken: Boolean,
    targetScale: Float,
    deviceTier: DeviceTier,
    fixedSurfaceScaled: Boolean,
    allowOptionalPost: Boolean,
): Boolean {
    if (!isEs3 || fboBroken || targetScale >= 0.999f) return false
    if (deviceTier == DeviceTier.CONSTRAINED && fixedSurfaceScaled && !allowOptionalPost) return false
    return true
}

/**
 * Resolve the offscreen `sceneFbo` dimensions for [GlesWorldRenderer].
 *
 * When [wantOffscreenScene] is `false`, or when [fixedSurfaceScaled] is `true` (meaning the
 * `SurfaceHolder` buffer is already scaled via `setFixedSize`), returns
 * `viewportWidth to viewportHeight` so offscreen [targetScale] is never multiplied onto an
 * already downscaled surface.
 */
internal fun resolveGlesOffscreenSceneDimensions(
    viewportWidth: Int,
    viewportHeight: Int,
    targetScale: Float,
    wantOffscreenScene: Boolean,
    fixedSurfaceScaled: Boolean,
): Pair<Int, Int> = if (wantOffscreenScene && !fixedSurfaceScaled) {
    GlesRenderScaleController.scaledDimensions(viewportWidth, viewportHeight, targetScale)
} else {
    viewportWidth to viewportHeight
}

/**
 * Resolve the next [GlesSurfaceScaleAction] for [GlesWorldRenderer] across all device tiers.
 *
 * Healthy OpenGL ES 3.0 devices on [DeviceTier.STANDARD] and [DeviceTier.HIGH_END] scale offscreen
 * in [GlesPostBloomPass] instead of mutating the `SurfaceHolder` buffer size; if fixed-size scaling
 * was previously active (e.g. before upgrading from [DeviceTier.CONSTRAINED] or entering healthy
 * ES 3.0 mode), this resets [surfaceScaleState] and returns [GlesSurfaceScaleAction.RESTORE_NATIVE]
 * once so the caller restores layout sizing via `SurfaceHolder.setSizeFromLayout()`.
 *
 * [DeviceTier.CONSTRAINED] devices always use fixed-size surface scaling even on healthy ES 3.0
 * contexts so the display compositor handles scaling without offscreen `sceneFbo` VRAM or blit
 * overhead.
 */
internal fun resolveGlesWorldSurfaceScaleAction(
    surfaceScaleState: GlesSurfaceScaleState,
    isHealthyEs3Fbo: Boolean,
    deviceTier: DeviceTier,
    batterySaverEnabled: Boolean = false,
    pictureInPictureMode: Boolean = false,
    thermalTier: ThermalHeadroomTier = ThermalHeadroomTier.NORMAL,
): GlesSurfaceScaleAction {
    if (isHealthyEs3Fbo && deviceTier != DeviceTier.CONSTRAINED) {
        if (!surfaceScaleState.fixedSizeApplied) return GlesSurfaceScaleAction.NO_OP
        surfaceScaleState.reset()
        return GlesSurfaceScaleAction.RESTORE_NATIVE
    }
    return surfaceScaleState.resolveAction(
        deviceTier = deviceTier,
        batterySaverEnabled = batterySaverEnabled,
        pictureInPictureMode = pictureInPictureMode,
        thermalTier = thermalTier,
    )
}

/**
 * Pure-Kotlin transform updater backing `GlesWorldRenderer.updateObjectTransform`.
 * Returns early without mutating [d] when `attachmentWorldTransform` returns `null`
 * (e.g. a linkset child arriving before its attachment root), matching Filament's `WorldRenderer`.
 */
internal fun updateGlesObjectTransform(
    d: GlesDrawnObject,
    o: SimObject,
    pos: Vec3,
    rot: Quat,
    ownerAv: SimObject?,
    attachRoot: SimObject?,
    avatarTracker: SharedAvatarPoseCoordinator,
    scene: SceneStore,
    attachmentScratch: SharedAvatarPoseCoordinator.AttachmentWorldTransformScratch? = null,
    txScratch: FloatArray? = null,
    nowNanos: Long? = null,
) {
    val px: Float
    val py: Float
    val pz: Float
    val qx: Float
    val qy: Float
    val qz: Float
    val qw: Float
    val sx: Float
    val sy: Float
    val sz: Float
    when {
        o.isAvatar -> {
            px = pos.x
            py = pos.y
            pz = pos.z
            qx = rot.x
            qy = rot.y
            qz = rot.z
            qw = rot.w
            sx = 1f
            sy = 1f
            sz = 1f
        }

        ownerAv != null && attachRoot != null -> {
            val scratch = attachmentScratch ?: SharedAvatarPoseCoordinator.AttachmentWorldTransformScratch()
            val ok =
                avatarTracker.attachmentWorldTransformInto(
                    avatar = ownerAv,
                    avatarWorldPos = pos,
                    avatarWorldRot = rot,
                    attachRoot = attachRoot,
                    member = o,
                    scene = scene,
                    isRigged = d.isRiggedAttachment,
                    out = scratch,
                    isAnimesh = d.isAnimesh && d.riggedSkin != null,
                    nowNanos = nowNanos ?: scene.currentTimeNanos(),
                )
            if (!ok) return
            px = scratch.px
            py = scratch.py
            pz = scratch.pz
            qx = scratch.qx
            qy = scratch.qy
            qz = scratch.qz
            qw = scratch.qw
            sx = scratch.sx
            sy = scratch.sy
            sz = scratch.sz
        }

        d.isAnimesh -> {
            val rootWt = if (d.animeshRootLocalId != null && d.animeshRootLocalId != o.localId) {
                scene.get(d.animeshRootLocalId)?.let { root ->
                    if (nowNanos != null) {
                        scene.interpolatedWorldTransform(root, nowNanos)
                    } else {
                        scene.worldTransform(root)
                    }
                }
            } else {
                null
            }
            val effectivePos = rootWt?.first ?: pos
            val effectiveRot = rootWt?.second ?: rot
            px = effectivePos.x
            py = effectivePos.y
            pz = effectivePos.z
            qx = effectiveRot.x
            qy = effectiveRot.y
            qz = effectiveRot.z
            qw = effectiveRot.w
            sx = 1f
            sy = 1f
            sz = 1f
        }

        else -> {
            px = pos.x
            py = pos.y
            pz = pos.z
            qx = rot.x
            qy = rot.y
            qz = rot.z
            qw = rot.w
            sx = abs(o.scale.x)
            sy = abs(o.scale.y)
            sz = abs(o.scale.z)
        }
    }
    val matrixOut = txScratch ?: FloatArray(16)
    Geometry.transform(px, py, pz, qx, qy, qz, qw, sx, sy, sz, out = matrixOut)
    if (matrixOut.contentEquals(d.tx)) {
        return
    }
    matrixOut.copyInto(d.tx, destinationOffset = 0, startIndex = 0, endIndex = 16)
    d.appliedAttachmentTransformSignature = SharedAvatarPoseCoordinator.INVALID_ATTACHMENT_TRANSFORM_SIGNATURE
    d.worldCenterPos = Vec3(px, py, pz)
    d.worldCenterRot = Quat(qx, qy, qz, qw)
    d.appliedScale = Vec3(sx, sy, sz)
    d.worldHalfExtents =
        Vec3(
            maxOf(0.04f, abs(sx) * d.localHalfExtents.x),
            maxOf(0.04f, abs(sy) * d.localHalfExtents.y),
            maxOf(0.04f, abs(sz) * d.localHalfExtents.z),
        )
}

/**
 * Pure-Kotlin GPU/CPU skinning strategy selected for a rigged mesh or [AvatarBodyMesh]
 * under a backend bone budget.
 */
internal sealed class GlesRiggedSkinningPlan {
    /** All faces upload with original joint indices and share one full `boneScratch` palette. */
    data class DirectGpu(
        val faces: List<MeshFace>,
        val boneCount: Int,
    ) : GlesRiggedSkinningPlan()

    /** All faces share one mesh-level compacted palette via [MeshSkinner.compactMeshJoints]. */
    data class MeshCompacted(
        val compacted: MeshSkinner.CompactedRiggedMesh,
    ) : GlesRiggedSkinningPlan()

    /** Per-face compaction via [MeshSkinner.compactFaceJoints] (all-GPU or mixed GPU/CPU). */
    data class PerFaceCompacted(
        val compactedFaces: List<MeshSkinner.CompactedRiggedFace?>,
        val allFacesCompacted: Boolean,
    ) : GlesRiggedSkinningPlan()

    /** CPU vertex skinning via [MeshSkinner.skinFace]. */
    data object CpuOnly : GlesRiggedSkinningPlan()
}

internal fun planGlesRiggedMeshSkinning(
    faces: List<MeshFace>,
    skinJointCount: Int,
    canGpuSkin: Boolean,
    maxBonesSupported: Int,
): GlesRiggedSkinningPlan {
    if (!canGpuSkin || faces.isEmpty() || skinJointCount <= 0 || maxBonesSupported <= 0) {
        return GlesRiggedSkinningPlan.CpuOnly
    }
    val allFacesRigged = faces.all { it.isRigged }
    if (allFacesRigged && skinJointCount <= maxBonesSupported) {
        return GlesRiggedSkinningPlan.DirectGpu(faces = faces, boneCount = skinJointCount)
    }
    if (allFacesRigged) {
        val meshCompacted = MeshSkinner.compactMeshJoints(faces, skinJointCount, maxBonesSupported)
        if (meshCompacted != null) {
            return GlesRiggedSkinningPlan.MeshCompacted(compacted = meshCompacted)
        }
    }
    val compacted =
        faces.map { face ->
            if (face.isRigged) {
                MeshSkinner.compactFaceJoints(face, skinJointCount, maxBonesSupported)
            } else {
                null
            }
        }
    if (compacted.any { it != null }) {
        return GlesRiggedSkinningPlan.PerFaceCompacted(
            compactedFaces = compacted,
            allFacesCompacted = allFacesRigged && compacted.all { it != null },
        )
    }
    return GlesRiggedSkinningPlan.CpuOnly
}

internal fun planGlesAvatarBodySkinning(
    canGpuSkin: Boolean,
    maxBonesSupported: Int,
    faces: List<MeshFace> = AvatarBodyMesh.FACES,
    skinJointCount: Int = AvatarBodyMesh.SKIN.jointNames.size,
): GlesRiggedSkinningPlan {
    if (!canGpuSkin || faces.isEmpty() || skinJointCount <= 0 || maxBonesSupported <= 0) {
        return GlesRiggedSkinningPlan.CpuOnly
    }
    if (skinJointCount <= maxBonesSupported) {
        return GlesRiggedSkinningPlan.DirectGpu(faces = faces, boneCount = skinJointCount)
    }
    val compacted =
        faces.map { face ->
            MeshSkinner.compactFaceJoints(face, skinJointCount, maxBonesSupported)
        }
    return if (compacted.all { it != null }) {
        GlesRiggedSkinningPlan.PerFaceCompacted(
            compactedFaces = compacted,
            allFacesCompacted = true,
        )
    } else {
        GlesRiggedSkinningPlan.CpuOnly
    }
}

/**
 * Pure-Kotlin geometry signature helper for [GlesWorldRenderer] and [GlesHudPass].
 * Keyed by [maxBonesSupported] so rigged VBOs rebuild immediately if deferred `RIGGED_MESH`
 * compilation falls back from ES 3.0 (255 bones) to ES 2.0 (24 bones), while callers that omit
 * [maxBonesSupported] (such as HUD prims) keep a stable default signature.
 * Includes [attachmentPoint] so moving an attachment between slots invalidates cached render state.
 */
fun computeGlesObjectSignature(
    o: SimObject,
    lod: String?,
    ownerKey: Long,
    gpuSkinningEnabled: Boolean = false,
    maxBonesSupported: Int = GlesShaderCatalog.MAX_GPU_BONES_ES3,
    attachmentPoint: Int = 0,
    animeshRootLocalId: Long = if (o.isAnimesh) o.localId else 0L,
    foliageTerrainKey: Long = 0L,
): Int {
    var h = o.pcode.hashCode()
    h = h * 31 + (o.treeSpecies ?: -1)
    h = h * 31 + foliageTerrainKey.hashCode()
    h = h * 31 + (o.sculpt?.hashCode() ?: o.params.hashCode())
    h = h * 31 + (lod?.hashCode() ?: 0)
    h = h * 31 + Geometry.mirrorMask(o.scale.x, o.scale.y, o.scale.z)
    h = h * 31 + (PlanarUvProjector.cacheKey(o.textures, o.scale)?.hashCode() ?: 0)
    h = h * 31 + ownerKey.hashCode()
    h = h * 31 + attachmentPoint
    h = h * 31 + (if (o.flexible != null) 1 else 0)
    h = h * 31 + (if (o.isAnimesh) 1 else 0)
    h = h * 31 + animeshRootLocalId.hashCode()
    h = h * 31 + (if (gpuSkinningEnabled) 1 else 0)
    h = h * 31 + maxBonesSupported
    return h
}

/**
 * Resolve the effective normal-map texture UUID for a GLES draw item on ES 3.0.
 *
 * Returns `null` on ES 2.0 or for ARC JellyDolls. Otherwise delegates glTF PBR precedence and
 * legacy `RenderMaterials` `NormMap` fallback to [resolveEffectiveNormalTextureId] and resolves
 * Bakes on Mesh (`IMG_USE_BAKED_*`) sentinels through [AvatarAppearanceResolver.resolveTexture]
 * when the face belongs to an avatar attachment.
 */
fun resolveGlesNormalTextureId(
    isEs3: Boolean,
    isJelly: Boolean,
    pbr: ResolvedPbr?,
    legacyMaterial: LegacyMaterial?,
    mediaTextureId: UUID? = null,
    hasOwnerAvatar: Boolean = false,
    ownerAppearance: AvatarAppearanceState? = null,
    ownerAvatarTextures: TextureEntry? = null,
    localBomOverride: ((Int) -> UUID?)? = null,
): UUID? {
    if (!isEs3 || isJelly) return null
    val rawNormalId = resolveEffectiveNormalTextureId(pbr, legacyMaterial, mediaTextureId)
    return AvatarAppearanceResolver.resolveSecondaryTexture(
        id = rawNormalId,
        hasOwnerAvatar = hasOwnerAvatar,
        state = ownerAppearance,
        avatarObjectTextures = ownerAvatarTextures,
        localBomOverride = localBomOverride,
    )
}

/**
 * Resolve the effective metallic-roughness or legacy specular-map texture UUID bound to unit 2
 * (`uMetallicRoughnessMap`) for a GLES draw item on ES 3.0.
 *
 * Returns `null` on ES 2.0 or for ARC JellyDolls. Otherwise enforces strict glTF PBR precedence
 * over legacy `RenderMaterials` `SpecMap` via [resolveEffectiveMrOrSpecTextureId] and resolves
 * Bakes on Mesh (`IMG_USE_BAKED_*`) sentinels through [AvatarAppearanceResolver.resolveTexture]
 * when the face belongs to an avatar attachment.
 */
internal fun resolveGlesMrOrSpecTextureId(
    isEs3: Boolean,
    isJelly: Boolean,
    pbr: ResolvedPbr?,
    legacyMaterial: LegacyMaterial?,
    mediaTextureId: UUID? = null,
    hasOwnerAvatar: Boolean = false,
    ownerAppearance: AvatarAppearanceState? = null,
    ownerAvatarTextures: TextureEntry? = null,
    localBomOverride: ((Int) -> UUID?)? = null,
): UUID? {
    if (!isEs3 || isJelly) return null
    val rawMrOrSpecId = resolveEffectiveMrOrSpecTextureId(pbr, legacyMaterial, mediaTextureId, hud = false)
    return AvatarAppearanceResolver.resolveSecondaryTexture(
        id = rawMrOrSpecId,
        hasOwnerAvatar = hasOwnerAvatar,
        state = ownerAppearance,
        avatarObjectTextures = ownerAvatarTextures,
        localBomOverride = localBomOverride,
    )
}

/**
 * Pure-Kotlin teardown helper for [GlesWorldRenderer] pass 0c (`planarMirrorPass`) when
 * [canRunMirror] is `false`. Releases allocated mirror FBO targets immediately so VRAM is not
 * retained under `BudgetTier.BALANCED` or after teleporting to probe-less regions, and marks the
 * pass skipped when unallocated.
 */
internal fun handleGlesPlanarMirrorDisabled(
    canRunMirror: Boolean,
    hasAllocatedTargets: Boolean,
    releaseTargets: () -> Unit,
    markSkippedThisFrame: () -> Unit,
): Boolean {
    if (canRunMirror) return false
    return if (hasAllocatedTargets) {
        releaseTargets()
        true
    } else {
        markSkippedThisFrame()
        false
    }
}

/**
 * Outcome of [runGlesDeviceTierSwitch] coordinating EGL context acquisition around runtime
 * [DeviceTier] transitions in [GlesWorldRenderer.drainPendingDeviceTier].
 */
internal enum class GlesDeviceTierSwitchResult {
    /** GL was not yet initialized; only non-GL tier state was updated. */
    APPLIED_NON_GL_ONLY,

    /** EGL context was made current and both non-GL and GL cleanup completed. */
    APPLIED_WITH_GL,

    /** EGL reported `CONTEXT_LOST`; non-GL tier state was updated and [onContextLost] ran without GL deletes. */
    CONTEXT_LOST,

    /** EGL reported `NOT_READY` or `SURFACE_ERROR`; tier change was re-queued for the next ready frame. */
    DEFERRED,
}

/**
 * Pure-Kotlin coordinator that guards all GPU deletes and evictions during
 * [GlesWorldRenderer.drainPendingDeviceTier] behind a single EGL `makeCurrent` check.
 *
 * - When [glInitialized] is `false`, updates only non-GL state without touching EGL.
 * - On [GlesEglStatus.OK], updates non-GL state and runs [applyGlCleanup] under the current context.
 * - On [GlesEglStatus.CONTEXT_LOST], updates non-GL state so recovery `initGl` picks up the new tier
 *   and delegates to [onContextLost] without issuing GL deletes.
 * - On [GlesEglStatus.NOT_READY] or [GlesEglStatus.SURFACE_ERROR], re-queues [nextTier] via
 *   [requeueTier] without committing tier state or issuing GL deletes so the next ready frame completes.
 */
internal fun runGlesDeviceTierSwitch(
    nextTier: DeviceTier,
    glInitialized: Boolean,
    makeCurrentStatus: () -> GlesEglStatus,
    applyNonGlState: (DeviceTier) -> Unit,
    applyGlCleanup: (DeviceTier) -> Unit,
    onContextLost: () -> Unit,
    requeueTier: (DeviceTier) -> Unit,
): GlesDeviceTierSwitchResult {
    if (!glInitialized) {
        applyNonGlState(nextTier)
        return GlesDeviceTierSwitchResult.APPLIED_NON_GL_ONLY
    }
    return when (makeCurrentStatus()) {
        GlesEglStatus.OK -> {
            applyNonGlState(nextTier)
            applyGlCleanup(nextTier)
            GlesDeviceTierSwitchResult.APPLIED_WITH_GL
        }

        GlesEglStatus.CONTEXT_LOST -> {
            applyNonGlState(nextTier)
            onContextLost()
            GlesDeviceTierSwitchResult.CONTEXT_LOST
        }

        GlesEglStatus.SURFACE_ERROR, GlesEglStatus.NOT_READY -> {
            requeueTier(nextTier)
            GlesDeviceTierSwitchResult.DEFERRED
        }
    }
}

/**
 * Pure-Kotlin coordinator for releasing GLES offscreen FBO targets when
 * [GlesWorldRenderer.drainPendingDeviceTier] downgrades to [DeviceTier.CONSTRAINED].
 *
 * Ensures an EGL context is current before invoking `glDelete*` calls, skips GL deletion safely
 * when no targets are allocated or on `NOT_READY`/`SURFACE_ERROR`, and delegates `CONTEXT_LOST`
 * to [onContextLost].
 */
internal fun runGlesConstrainedTierOffscreenRelease(
    nextTier: DeviceTier,
    glInitialized: Boolean,
    hasAllocatedTargets: Boolean,
    makeCurrentStatus: () -> GlesEglStatus,
    releaseOffscreenTargets: () -> Unit,
    resetLocalProbeBinding: () -> Unit,
    refreshGpuMemoryStats: () -> Unit,
    onContextLost: () -> Unit,
): Boolean {
    if (nextTier != DeviceTier.CONSTRAINED) return false
    resetLocalProbeBinding()
    if (!glInitialized || !hasAllocatedTargets) return false
    return when (makeCurrentStatus()) {
        GlesEglStatus.OK -> {
            releaseOffscreenTargets()
            refreshGpuMemoryStats()
            true
        }

        GlesEglStatus.CONTEXT_LOST -> {
            onContextLost()
            false
        }

        GlesEglStatus.SURFACE_ERROR, GlesEglStatus.NOT_READY -> false
    }
}

/**
 * Pure-Kotlin coordinator for switching [GlesShaderLibrary.shaderProfile] when
 * [GlesWorldRenderer.drainPendingDeviceTier] transitions into or out of [DeviceTier.CONSTRAINED].
 *
 * Ensures an EGL context is current before deleting evicted GL programs, skips safely when the
 * profile is unchanged or the surface is not yet ready (letting the next `renderFrame` complete
 * the switch), and delegates `CONTEXT_LOST` to [onContextLost].
 */
internal fun runGlesShaderProfileSwitch(
    nextTier: DeviceTier,
    currentProfile: GlesShaderProfile?,
    glInitialized: Boolean,
    makeCurrentStatus: () -> GlesEglStatus,
    switchProfile: (DeviceTier) -> Unit,
    onContextLost: () -> Unit,
): Boolean {
    val targetProfile = GlesShaderProfile.forDeviceTier(nextTier)
    if (!glInitialized || currentProfile == null || currentProfile == targetProfile) return false
    return when (makeCurrentStatus()) {
        GlesEglStatus.OK -> {
            switchProfile(nextTier)
            true
        }

        GlesEglStatus.CONTEXT_LOST -> {
            onContextLost()
            false
        }

        GlesEglStatus.SURFACE_ERROR, GlesEglStatus.NOT_READY -> false
    }
}

/**
 * Resolved active GLES local box reflection probe binding for a single frame.
 */
internal data class GlesLocalProbeBindingState(
    val texId: Int = 0,
    val uniforms: LocalBoxProbeBindingLogic.BoxProbeUniforms? = null,
)

internal const val GLES_LOCAL_PROBE_MIN_ACTIVE_WEIGHT: Float = 1e-4f

/**
 * Pure-Kotlin coordinator that advances [crossFade] and resolves the active GLES local box
 * reflection probe binding.
 *
 * When the camera leaves a ready box probe (`hasReadyBoxProbe == false`), preserves the previous
 * live cached cubemap handle and uniforms with the decaying [GlesLocalProbeCrossFade] weight until
 * the fade completes (`<= 1e-4f`) or the cached cubemap is evicted/retired/released.
 */
internal inline fun resolveGlesLocalProbeBinding(
    crossFade: GlesLocalProbeCrossFade,
    dtSeconds: Float,
    readyProbeTex: Int,
    hasReadyBoxProbe: Boolean,
    previousTexId: Int,
    previousUniforms: LocalBoxProbeBindingLogic.BoxProbeUniforms?,
    isTextureCached: (Int) -> Boolean,
    buildReadyUniforms: (weight: Float) -> LocalBoxProbeBindingLogic.BoxProbeUniforms,
): GlesLocalProbeBindingState {
    val effectiveHasReadyBoxProbe = hasReadyBoxProbe && readyProbeTex != 0
    val fadeWeight = crossFade.update(effectiveHasReadyBoxProbe, dtSeconds)
    if (effectiveHasReadyBoxProbe && fadeWeight > GLES_LOCAL_PROBE_MIN_ACTIVE_WEIGHT) {
        return GlesLocalProbeBindingState(
            texId = readyProbeTex,
            uniforms = buildReadyUniforms(fadeWeight),
        )
    }
    if (!effectiveHasReadyBoxProbe &&
        fadeWeight > GLES_LOCAL_PROBE_MIN_ACTIVE_WEIGHT &&
        previousTexId != 0 &&
        previousUniforms != null &&
        isTextureCached(previousTexId)
    ) {
        return GlesLocalProbeBindingState(
            texId = previousTexId,
            uniforms = previousUniforms.copy(weight = fadeWeight),
        )
    }
    if (!effectiveHasReadyBoxProbe && fadeWeight > GLES_LOCAL_PROBE_MIN_ACTIVE_WEIGHT) {
        crossFade.reset()
    }
    return GlesLocalProbeBindingState()
}

/**
 * Resolves effective GLES world-face fullbright state, matching Filament's
 * [Materials.resolveUnlitFullbright] so `KHR_materials_unlit` glTF faces render unlit
 * even when `FaceAppearance.fullbright` is `false`, while suppressing unlit PBR routing
 * on ARC JellyDolls (`isJelly == true`).
 */
internal fun resolveGlesFaceFullbright(
    appFullbright: Boolean,
    pbr: ResolvedPbr?,
    isJelly: Boolean = false,
): Boolean = Materials.resolveUnlitFullbright(
    hud = false,
    fullbright = appFullbright,
    unlit = !isJelly && pbr?.unlit == true,
) > 0.5f

/**
 * Returns `true` when a captured GLES local reflection probe cubemap is ready to bind for shading.
 * Accepts both oriented-box (`isBox = true`) and sphere/ellipsoid (`isBox = false`) non-mirror
 * probes while rejecting planar mirrors (`isMirror = true`) and missing transforms/textures.
 */
internal fun isGlesLocalProbeReadyToBind(
    readyProbeTex: Int,
    probeParams: ReflectionProbeParams?,
    hasProbeTransform: Boolean,
): Boolean = readyProbeTex != 0 && probeParams != null && !probeParams.isMirror && hasProbeTransform

/**
 * Builds [LocalBoxProbeBindingLogic.BoxProbeUniforms] for a ready GLES non-mirror local reflection
 * probe, propagating `isSphere = !probeParams.isBox` so ES 3.0 shaders select ellipsoid vs box
 * falloff and parallax correction.
 */
internal fun buildGlesLocalProbeUniforms(
    probeParams: ReflectionProbeParams,
    center: Vec3,
    rotation: Quat,
    scale: Vec3,
    cubemapLevels: Int,
    reflectionProbeAmbiance: Double,
    weight: Float,
): LocalBoxProbeBindingLogic.BoxProbeUniforms = LocalBoxProbeBindingLogic.BoxProbeUniforms.fromTransform(
    center = center,
    rotation = rotation,
    halfExtents = Vec3(
        scale.x * 0.5f,
        scale.y * 0.5f,
        scale.z * 0.5f,
    ),
    maxMipLevel = (cubemapLevels - 1).coerceAtLeast(0).toFloat(),
    iblIntensity = LocalBoxProbeBindingLogic.resolveRadianceScale(reflectionProbeAmbiance),
    weight = weight,
    isSphere = !probeParams.isBox,
)
