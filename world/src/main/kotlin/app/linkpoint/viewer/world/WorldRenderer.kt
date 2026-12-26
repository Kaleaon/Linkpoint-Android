package app.linkpoint.viewer.world

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.view.Choreographer
import android.view.Display
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.ViewConfiguration
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.diagnostics.*
import app.linkpoint.core.env.AuroraAtmosphereFrame
import app.linkpoint.core.env.AuroraRenderSettings
import app.linkpoint.core.env.EnvSample
import app.linkpoint.core.env.WeatherFrame
import app.linkpoint.core.env.WeatherSettings
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.parcel.BanLineMode
import app.linkpoint.core.scene.*
import app.linkpoint.core.terrain.HeightmapSnapshot
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.BackgroundFramePrepWorker
import app.linkpoint.viewer.world.shared.BackgroundGeometryWorker
import app.linkpoint.viewer.world.shared.CubemapCaptureCoordinator
import app.linkpoint.viewer.world.shared.DiagnosticTextureInfo
import app.linkpoint.viewer.world.shared.FlexiScratchBuffers
import app.linkpoint.viewer.world.shared.FramePacingTelemetry
import app.linkpoint.viewer.world.shared.FreezeFrameClock
import app.linkpoint.viewer.world.shared.GizmoHandleId
import app.linkpoint.viewer.world.shared.LocalLightBudgeter
import app.linkpoint.viewer.world.shared.MainThreadMarshal
import app.linkpoint.viewer.world.shared.OwnedDrawnGeometryTracker
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
import app.linkpoint.viewer.world.shared.ProjectedGizmoState
import app.linkpoint.viewer.world.shared.ProjectedLookAtCrosshair
import app.linkpoint.viewer.world.shared.ProjectedScriptErrorBadge
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import app.linkpoint.viewer.world.shared.ReadyPackedGeometry
import app.linkpoint.viewer.world.shared.ResolvedEffectsBudget
import app.linkpoint.viewer.world.shared.SceneDrawCandidate
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedAvatarRevealCoordinator
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import app.linkpoint.viewer.world.shared.SharedGeometryKey
import app.linkpoint.viewer.world.shared.SharedHudControlCoordinator
import app.linkpoint.viewer.world.shared.SharedInWorldTouchGrabCoordinator
import app.linkpoint.viewer.world.shared.SharedMorphTargetBufferCache
import app.linkpoint.viewer.world.shared.SharedParticleStepCoordinator
import app.linkpoint.viewer.world.shared.SharedPendingRayTarget
import app.linkpoint.viewer.world.shared.SharedPredictivePreloadCoordinator
import app.linkpoint.viewer.world.shared.SharedProjectedWorldLabelCoordinator
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SharedSceneCuller
import app.linkpoint.viewer.world.shared.SharedSurfaceFrameRateApplier
import app.linkpoint.viewer.world.shared.SharedViewportPickCoordinator
import app.linkpoint.viewer.world.shared.SharedWaterPrimSyncCache
import app.linkpoint.viewer.world.shared.SharedWorldPickingSupport
import app.linkpoint.viewer.world.shared.SplitAvatarBodyOwnership
import app.linkpoint.viewer.world.shared.SplitSpecularPackCache
import app.linkpoint.viewer.world.shared.SplitTransmissionThicknessPackCache
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.ThrottledPssSampler
import app.linkpoint.viewer.world.shared.TransmissionThicknessChannelMask
import app.linkpoint.viewer.world.shared.ViewportGizmoCallbacks
import app.linkpoint.viewer.world.shared.ViewportGizmoConfig
import app.linkpoint.viewer.world.shared.ViewportGizmoController
import app.linkpoint.viewer.world.shared.VirtualAccessibilityTarget
import app.linkpoint.viewer.world.shared.WindowFrameMetricsBridge
import app.linkpoint.viewer.world.shared.defaultTextureUsage
import com.google.android.filament.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

/**
 * Draws the region with Filament: prims and meshes from the scene store, full avatars
 * (skinned system bodies, Bakes on Mesh, `.anim` keyframe blending, VisualParams morphs,
 * Animesh, and rigged/rigid body attachments), particles, 3D beacons, terrain and water.
 */
class WorldRenderer(
    internal val context: Context,
    internal val session: ViewerSession,
    internal val meshes: MeshFetcher,
    textureFetcher: app.linkpoint.core.image.TextureFetcher,
    internal val sculpts: SculptFetcher,
    internal val materialFetcher: MaterialFetcher,
    animFetcher: AnimFetcher? = null,
    internal val predictivePreloader: PredictiveTexturePreloader = PredictiveTexturePreloader(),
    internal val sharedPool: SharedRenderResourcePool = SharedRenderResourcePool(),
    internal val legacyMaterialFetcher: LegacyMaterialFetcher? = null,
    preloadedCorePayloads: Map<String, PreparedMaterialPayload>? = null,
    deferOptionalMaterials: Boolean = preloadedCorePayloads != null,
    requestedFilamentApi: FilamentBackendApi = FilamentBackendApi.OPENGL_ES,
    internal val memoryBudgetProfile: MemoryBudgetProfile = MemoryBudgetProfile.forAndroidContext(context),
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    internal val audioPcmTapProvider: VideoAudioPcmTapProvider? = null,
    internal val multiHudState: MultiHudState = MultiHudState(
        minScale = HUD_SCALE_MIN,
        maxScale = HUD_SCALE_MAX,
        maxOffset = HUD_OFFSET_MAX,
    ),
    internal val onHudStateMutated: (immediate: Boolean) -> Unit = {},
) : WorldRenderEngine,
    SurfaceHolder.Callback,
    Choreographer.FrameCallback {
    private var _avatarEffectsDelegate: WorldRendererAvatarEffectsDelegate? = WorldRendererAvatarEffectsDelegate(this)
    private val avatarEffectsDelegate: WorldRendererAvatarEffectsDelegate
        get() = _avatarEffectsDelegate ?: WorldRendererAvatarEffectsDelegate(this).also { _avatarEffectsDelegate = it }
    private var _diagnosticsDelegate: WorldRendererDiagnosticsDelegate? = WorldRendererDiagnosticsDelegate(this)
    private val diagnosticsDelegate: WorldRendererDiagnosticsDelegate
        get() = _diagnosticsDelegate ?: WorldRendererDiagnosticsDelegate(this).also { _diagnosticsDelegate = it }
    private var _environmentDelegate: WorldRendererEnvironmentDelegate? = WorldRendererEnvironmentDelegate(this)
    private val environmentDelegate: WorldRendererEnvironmentDelegate
        get() = _environmentDelegate ?: WorldRendererEnvironmentDelegate(this).also { _environmentDelegate = it }
    private var _frameLoopDelegate: WorldRendererFrameLoopDelegate? = WorldRendererFrameLoopDelegate(this)
    private val frameLoopDelegate: WorldRendererFrameLoopDelegate
        get() = _frameLoopDelegate ?: WorldRendererFrameLoopDelegate(this).also { _frameLoopDelegate = it }
    private var _hudDelegate: WorldRendererHudDelegate? = WorldRendererHudDelegate(this)
    private val hudDelegate: WorldRendererHudDelegate
        get() = _hudDelegate ?: WorldRendererHudDelegate(this).also { _hudDelegate = it }
    private var _materialTextureDelegate: WorldRendererMaterialTextureDelegate? = WorldRendererMaterialTextureDelegate(this)
    private val materialTextureDelegate: WorldRendererMaterialTextureDelegate
        get() = _materialTextureDelegate ?: WorldRendererMaterialTextureDelegate(this).also { _materialTextureDelegate = it }
    private var _particleDelegate: WorldRendererParticleDelegate? = WorldRendererParticleDelegate(this)
    private val particleDelegate: WorldRendererParticleDelegate
        get() = _particleDelegate ?: WorldRendererParticleDelegate(this).also { _particleDelegate = it }
    private var _sceneSyncDelegate: WorldRendererSceneSyncDelegate? = WorldRendererSceneSyncDelegate(this)
    internal val sceneSyncDelegate: WorldRendererSceneSyncDelegate
        get() = _sceneSyncDelegate ?: WorldRendererSceneSyncDelegate(this).also { _sceneSyncDelegate = it }

    @Volatile
    internal var deviceTier: DeviceTier = deviceTier

    @Volatile
    internal var lastResolvedBudget: MemoryBudgetProfile = memoryBudgetProfile

    override val backend: RenderEngineBackend = RenderEngineBackend.FILAMENT

    internal val engineInitResult: FilamentEngineInitResult<Engine> = createFilamentEngineWithFallback(
        requestedApi = requestedFilamentApi,
        createEngine = { api ->
            val isSoftwareGles = api == FilamentBackendApi.OPENGL_ES &&
                !RenderBackendProbe.isPostProcessingSupportedOnOpenGlEs(context)
            FilamentEngineConfigFactory.createEngine(
                api = api,
                deviceTier = deviceTier,
                memoryBudgetProfile = memoryBudgetProfile,
                workload = FilamentEngineWorkload.WORLD,
                isSoftwareOpenGlEs = isSoftwareGles,
            )
        },
        onVulkanInitFailed = { t ->
            android.util.Log.w("WorldRenderer", "Filament Vulkan init failed; falling back to OpenGL ES", t)
        },
        isAsynchronousModeEnabled = { engine -> engine.isAsynchronousModeEnabled() },
    )
    internal val engine: Engine = engineInitResult.engine
    val activeFilamentApi: FilamentBackendApi = engineInitResult.activeApi
    val vulkanFallbackReason: RenderFallbackReason? = engineInitResult.fallbackReason
    val isAsynchronousModeEnabled: Boolean = engineInitResult.asynchronousModeEnabled
    internal val renderer: Renderer = engine.createRenderer()
    internal val scene: Scene = engine.createScene()
    internal val view: View = engine.createView()
    internal val cameraEntity = EntityManager.get().create()
    internal val camera: Camera = engine.createCamera(cameraEntity)
    internal val mainHandler = Handler(Looper.getMainLooper())
    internal val pendingSwapChainDrainRunnable: Runnable = Runnable {
        if (!destroyed) {
            swapChainCoordinator.drainPending()
        }
    }
    internal val swapChainCoordinator: SwapChainLifecycleCoordinator<SwapChain> = SwapChainLifecycleCoordinator(
        flushAndWait = { timeoutNanos -> engine.flushAndWait(timeoutNanos) },
        destroySwapChain = { sc ->
            clearFirstFrameCallbackIfMatches(sc)
            engine.destroySwapChain(sc)
        },
        scheduleDeferredDrain = { delayMs ->
            mainHandler.removeCallbacks(pendingSwapChainDrainRunnable)
            mainHandler.postDelayed(pendingSwapChainDrainRunnable, delayMs)
        },
        cancelDeferredDrain = {
            mainHandler.removeCallbacks(pendingSwapChainDrainRunnable)
        },
    )
    internal val _videoRecordingState = MutableStateFlow(
        VideoRecordingSnapshot(resolution = VideoResolution.defaultForTier(deviceTier)),
    )

    @Volatile internal var videoRecorder: ViewportVideoRecorder? = null

    override val supportsViewportVideoRecording: Boolean = true
    override val videoRecordingState: StateFlow<VideoRecordingSnapshot> = _videoRecordingState.asStateFlow()

    @Volatile
    override var freezeFrameEnabled: Boolean = false

    internal fun evaluateVideoRecordingPolicy(availableStorageBytes: Long? = null): VideoRecordingDecision {
        val powerState = displayPowerMonitor.telemetry.value.powerState
        return resolveWorldVideoRecordingPolicy(
            deviceTier = deviceTier,
            graphicsPresetLevel = currentGraphicsPreset().level,
            budget = currentBudget,
            powerState = powerState,
            batterySaverEnabled = batterySaverEnabled || effectiveBatterySaver,
            gpuOverloaded = framePacing.isGpuOverloaded,
            availableStorageBytes = availableStorageBytes,
        )
    }

    override fun startVideoRecording(
        resolution: VideoResolution,
        metadata: SnapshotMetadata?,
        audioMode: VideoAudioMode,
    ): Boolean {
        if (destroyed) return false
        val decision = evaluateVideoRecordingPolicy(
            availableStorageBytes = ViewportVideoRecorder.defaultAvailableDiskBytes(context, context.cacheDir),
        )
        if (!decision.allowed) {
            val blockReason = decision.blockReason
            val stopReason = blockReason?.toVideoStopReason() ?: VideoStopReason.POWER_OR_THERMAL_POLICY
            val message = blockReason?.statusMessage ?: "Video recording is currently unavailable"
            _videoRecordingState.update {
                it.copy(
                    state = VideoRecordingState.ERROR,
                    lastStopReason = stopReason,
                    lastBlockReason = blockReason,
                    errorMessage = message,
                )
            }
            return false
        }
        val tierClampedResolution = VideoResolution.clampForTier(resolution, deviceTier)
        val requestedCap = tierClampedResolution.toPolicyCap()
        val policyCap = decision.resolveResolution(requestedCap)
        val effectiveResolution = VideoResolution.clampForPolicyCap(tierClampedResolution, policyCap)
        val effectiveBitrateBps = minOf(
            decision.resolveBitrateBps(requestedCap),
            effectiveResolution.bitrateBps,
        )
        val recorder = videoRecorder ?: ViewportVideoRecorder(
            context = context,
            engine = engine,
            deviceTier = deviceTier,
            _state = _videoRecordingState,
            audioTapProvider = audioPcmTapProvider,
        ).also { videoRecorder = it }
        val started = recorder.start(
            resolution = effectiveResolution,
            metadata = metadata,
            bitrateBps = effectiveBitrateBps,
            maxDurationMs = decision.maxDurationMs,
            minFreeStorageBytes = decision.minFreeStorageBytes,
            lowStorageStopFloorBytes = decision.lowStorageStopFloorBytes,
            audioMode = audioMode,
            allowRotationFallback = !arCoreSessionActive,
        )
        if (started && freezeFrameEnabled) {
            freezeFrameEnabled = false
            forceSync = true
        }
        return started
    }

    internal fun evaluateReplayBufferPolicy(availableStorageBytes: Long? = null): app.linkpoint.core.scene.ReplayBufferDecision {
        val powerState = displayPowerMonitor.telemetry.value.powerState
        return resolveWorldReplayBufferPolicy(
            deviceTier = deviceTier,
            graphicsPresetLevel = currentGraphicsPreset().level,
            budget = currentBudget,
            powerState = powerState,
            batterySaverEnabled = batterySaverEnabled || effectiveBatterySaver,
            gpuOverloaded = framePacing.isGpuOverloaded,
            availableStorageBytes = availableStorageBytes,
        )
    }

    override fun stopVideoRecording(reason: VideoStopReason) {
        videoRecorder?.stop(reason)
    }

    override fun armReplayBuffer(
        resolution: VideoResolution,
        windowSeconds: Int,
        audioMode: VideoAudioMode,
    ): Boolean {
        if (destroyed) return false
        val decision = evaluateReplayBufferPolicy(
            availableStorageBytes = ViewportVideoRecorder.defaultAvailableDiskBytes(context, context.cacheDir),
        )
        if (!decision.allowed) {
            val blockReason = decision.blockReason
            val stopReason = blockReason?.toVideoStopReason() ?: VideoStopReason.POWER_OR_THERMAL_POLICY
            val message = blockReason?.statusMessage ?: "Instant Replay is currently unavailable"
            _videoRecordingState.update {
                it.copy(
                    state = VideoRecordingState.ERROR,
                    lastStopReason = stopReason,
                    lastBlockReason = blockReason,
                    errorMessage = message,
                )
            }
            return false
        }
        val tierClampedResolution = VideoResolution.clampForTier(resolution, deviceTier)
        val requestedCap = tierClampedResolution.toPolicyCap()
        val policyCap = decision.resolveResolution(requestedCap)
        val effectiveResolution = VideoResolution.clampForPolicyCap(tierClampedResolution, policyCap)
        val effectiveBitrateBps = minOf(
            decision.resolveBitrateBps(requestedCap),
            effectiveResolution.bitrateBps,
        )
        val recorder = videoRecorder ?: ViewportVideoRecorder(
            context = context,
            engine = engine,
            deviceTier = deviceTier,
            _state = _videoRecordingState,
            audioTapProvider = audioPcmTapProvider,
        ).also { videoRecorder = it }
        return recorder.armReplayBuffer(
            resolution = effectiveResolution,
            bitrateBps = effectiveBitrateBps,
            windowSeconds = decision.clampWindowSeconds(windowSeconds),
            maxBufferBytes = decision.maxBufferBytes,
            lowStorageStopFloorBytes = decision.lowStorageStopFloorBytes,
            audioMode = audioMode,
            allowRotationFallback = !arCoreSessionActive,
        )
    }

    override fun disarmReplayBuffer(reason: VideoStopReason) {
        videoRecorder?.disarmReplayBuffer(reason)
    }

    override fun saveReplayClip(metadata: SnapshotMetadata?): Boolean {
        if (destroyed) return false
        val recorder = videoRecorder ?: return false
        val decision = evaluateReplayBufferPolicy()
        return recorder.saveReplayClip(
            metadata = metadata,
            minFreeStorageBytes = decision.minFreeStorageBytes,
        )
    }

    override suspend fun extractTrailingReplayMp4(trailingDurationMs: Long): ReplayMicroVideoClip? {
        if (destroyed) return null
        val recorder = videoRecorder ?: return null
        return withContext(Dispatchers.IO) {
            recorder.extractTrailingReplayMp4(trailingDurationMs = trailingDurationMs)
        }
    }
    internal var lastBackgroundWarmupNanos: Long = 0L
    internal var lastRetiredReclaimNanos: Long = 0L
    internal val textureDestroyer = FilamentTextureDestroyer(engine)
    internal val materials = Materials(
        engine = engine,
        context = context,
        preloadedCorePayloads = preloadedCorePayloads,
        deferOptionalMaterials = deferOptionalMaterials,
        targetApi = activeFilamentApi.toMaterialTargetApi(),
        deviceTier = deviceTier,
        isTexturePendingDestroy = textureDestroyer::isPendingDestroy,
    )

    /**
     * False only on software OpenGL ES renderers (SwiftShader/llvmpipe/Android emulator), where
     * `Texture.generateMipmaps(engine)` (notably `glGenerateMipmap(GL_TEXTURE_2D_ARRAY)` on
     * `SRGB8_A8` terrain detail arrays) stalls/wedges Filament's OpenGL ES backend thread during
     * multi-teleport soaks. Vulkan and real OpenGL ES GPUs keep full GPU mipmap generation.
     */
    internal val gpuMipmapGenerationSupported: Boolean =
        activeFilamentApi != FilamentBackendApi.OPENGL_ES ||
            RenderBackendProbe.isGpuMipmapGenerationSupportedOnOpenGlEs(context)

    /**
     * False only on software OpenGL ES renderers (SwiftShader/llvmpipe/Android emulator), where
     * Filament's heavy `shadingModel : lit` PBR materials (`prim_lit*`, `terrain`) wedge
     * `FEngine::loop` on the first populated world frame. Routing prims, avatars, hidden faces,
     * and terrain chunks to the existing lightweight unlit diffuse materials (`prim`, `prim_mask`,
     * `prim_blend`) with sRGB output avoids compiling or drawing `prim_lit`/`terrain` on
     * SwiftShader while keeping Vulkan and real OpenGL ES GPUs 100% unchanged.
     */
    internal val litMaterialSupported: Boolean =
        activeFilamentApi != FilamentBackendApi.OPENGL_ES ||
            RenderBackendProbe.isLitMaterialSupportedOnOpenGlEs(context)

    internal val gpuTextures = GpuTextures(
        engine = engine,
        fetcher = textureFetcher,
        sharedPool = sharedPool,
        initialBudgetBytes = memoryBudgetProfile.gpuTextureBudgetBytes,
        textureDestroyer = textureDestroyer,
        deviceTier = deviceTier,
        allowGpuMipmapGeneration = gpuMipmapGenerationSupported,
    )
    internal val textureFetcherRef = textureFetcher
    val lighting = Lighting()
    // The flat-colour skybox is handed directly to ReflectionsManager below, which
    // owns every world skybox transition (initial flat -> cubemap -> uninstalled flat).

    internal class Drawn(
        val entity: Int,
        val signature: Int,
        val faces: List<GpuFace>,
        val apps: List<FaceAppearance?>,
        val owner: Scene,
        val ownsFaces: Boolean = false,
        val ownedFaces: BooleanArray? = null,
        val isRiggedAttachment: Boolean = false,
        val isAnimesh: Boolean = false,
        val animeshRootLocalId: Long? = null,
        val ownerAvatarLocalId: Long? = null,
        val riggedSkin: LlMesh.MeshSkin? = null,
        val jointBounds: MeshSkinner.JointBounds? = null,
        val cpuSkinningFaces: List<MeshFace>? = null,
        val baseFlexMesh: List<MeshFace>? = null,
        val isGpuSkinned: Boolean = false,
        val boneCount: Int = 0,
        var skinningBuffer: SkinningBuffer? = null,
        val morphTargetBuffer: MorphTargetBuffer? = null,
        val activeJointIndices: IntArray? = null,
        var appliedCastShadows: Boolean = true,
        val isSelfAvatar: Boolean = false,
        val isBodyAttachment: Boolean = false,
        val isSelfAttachment: Boolean = false,
        val attachmentPointName: String? = null,
        val meshAssetId: String? = null,
        val meshLod: String? = null,
        val geometryKind: String = "Prim",
        var localHalfExtents: Vec3 = Vec3(0.5f, 0.5f, 0.5f),
        var cullingLocalHalfExtents: Vec3 = localHalfExtents,
        val isolatedMaterialKey: Long = 0L,
        var mirrorLocalId: Long = 0L,
    ) {
        var tx = FloatArray(16)
        var worldCenterPos: Vec3 = Vec3.ZERO
        var worldCenterRot: Quat = Quat.IDENTITY
        var appliedScale: Vec3 = Vec3(1f, 1f, 1f)
        var worldHalfExtents: Vec3 = localHalfExtents
        var cullingWorldHalfExtents: Vec3 = cullingLocalHalfExtents
        var posedCullRadius: Float = 0f
        var appliedPoseRevision: Long = -1L
        var appliedVertexMorphRevision: Long = 0L
        var appliedVertexMorphs: ClassicVertexMorphWeights = ClassicVertexMorphWeights.NEUTRAL
        var appliedAttachmentTransformSignature: Long = SharedAvatarPoseCoordinator.INVALID_ATTACHMENT_TRANSFORM_SIGNATURE
        var appliedJellyDoll: Boolean = false
        val applied = arrayOfNulls<UUID>(faces.size)
        val appliedHidden = BooleanArray(faces.size)
        val appliedHighlightTransparent = BooleanArray(faces.size)
        val appliedIsBom = BooleanArray(faces.size)

        /** Resolved-PBR fingerprint per face (design §6, step 4): refreshTextures
         * re-applies the instance when this moves, so a material asset that arrives
         * after the face was built still lands its factors/texture/transform.
         * MIN_VALUE is the never-applied sentinel — a real fingerprint can be any
         * Int, but the first refresh always applies anyway (buildDrawn's instance
         * already carries the same resolve), so a collision costs nothing. */
        val pbrFp = IntArray(faces.size) { Int.MIN_VALUE }

        /** The effective texture id per face for the other three PBR channels
         * (design §6, step 5), tracked separately from [applied] (base colour):
         * a channel whose texture is still downloading must not block the face's
         * other channels, and its id stays unrecorded until its texture binds, so
         * the next sync re-applies the face with it. A null entry means the slot
         * has no texture (or it has not bound yet). */
        val appliedNormal = arrayOfNulls<UUID>(faces.size)
        val appliedLuminanceBump = arrayOfNulls<UUID>(faces.size)
        val appliedLuminanceBumpUsage = arrayOfNulls<TextureUsage>(faces.size)
        val appliedMr = arrayOfNulls<UUID>(faces.size)
        val appliedOcclusion = arrayOfNulls<UUID>(faces.size)
        val appliedEmissive = arrayOfNulls<UUID>(faces.size)
        val appliedSpecular = arrayOfNulls<UUID>(faces.size)
        val appliedSpecularColor = arrayOfNulls<UUID>(faces.size)
        val appliedSpecularChannelMask = FloatArray(faces.size)
        val appliedSpecularPacked = BooleanArray(faces.size)
        val appliedClearcoat = arrayOfNulls<UUID>(faces.size)
        val appliedClearcoatNormal = arrayOfNulls<UUID>(faces.size)
        val appliedSheen = arrayOfNulls<UUID>(faces.size)
        val appliedAnisotropy = arrayOfNulls<UUID>(faces.size)
        val appliedExtPbrReady = BooleanArray(faces.size)
        val appliedTransmission = arrayOfNulls<UUID>(faces.size)
        val appliedThickness = arrayOfNulls<UUID>(faces.size)
        val appliedTransmissionThicknessChannelMask = FloatArray(faces.size)
        val appliedTransmissionThicknessPacked = BooleanArray(faces.size)

        /** Pending replacement texture UUIDs per face requested while the previous texture stays bound. */
        val desiredBase = arrayOfNulls<UUID>(faces.size)
        val desiredNormal = arrayOfNulls<UUID>(faces.size)
        val desiredMr = arrayOfNulls<UUID>(faces.size)
        val desiredOcclusion = arrayOfNulls<UUID>(faces.size)
        val desiredEmissive = arrayOfNulls<UUID>(faces.size)
        val desiredSpecular = arrayOfNulls<UUID>(faces.size)

        /** True when face `i` currently binds a predictive low-res preview mipmap awaiting full-res promotion. */
        val appliedPreview = BooleanArray(faces.size)

        /** True when any secondary PBR texture on face `i` is currently a predictive preview mipmap. */
        val appliedPbrPreview = BooleanArray(faces.size)

        fun ownsFace(index: Int): Boolean = SplitAvatarBodyOwnership.ownsFace(index, ownsFaces, ownedFaces)

        val hasOwnedFaces: Boolean =
            SplitAvatarBodyOwnership.hasOwnedFaces(faces.size, ownsFaces, ownedFaces)

        val ownedGeometryBytes: Long =
            SplitAvatarBodyOwnership.computeOwnedGeometryBytes(
                faces = faces,
                ownsFaces = ownsFaces,
                ownedFaces = ownedFaces,
                estimatedBytesOf = { it.estimatedGpuBytes() },
            )
        val appliedShaderPath = Array(faces.size) { "uninitialized" }
        val appliedPbrAlpha = arrayOfNulls<String>(faces.size)
        val appliedInvisibleTex = BooleanArray(faces.size)
        val appliedFaceAlpha = FloatArray(faces.size) { 1f }

        /** Lit-blend policy state active when face material instances were last applied. */
        val appliedLitBlendAllowed = BooleanArray(faces.size) { true }

        /** Two-pass double-sided blend policy state active when face material instances were last applied. */
        val appliedTwoPassBlendAllowed = BooleanArray(faces.size) { true }

        /** Secondary material map policy state active when face material instances were last applied. */
        val appliedAllowSecondaryMaps = BooleanArray(faces.size)

        /** [Materials.coreLitMaterialGeneration] active when face material instances were last applied. */
        val appliedCoreLitGeneration = IntArray(faces.size) { Int.MIN_VALUE }

        /** Active local box reflection probe bucket (`0L` = none) last applied to this object. */
        var appliedLocalProbeId: Long = 0L

        /** True while hidden by CameraInsideAlphaPolicy (issue #51). */
        var hiddenByCameraInsideAlpha = false

        /** True while hidden by CPU software Hi-Z occlusion culling (preserving GPU buffers). */
        var hiddenByOcclusion = false

        /** Number of consecutive syncs this entity's GPU buffers have been retained while occluded. */
        var occludedFramesRetained = 0

        /** True when removed from the active Filament Scene for any visibility reason. */
        val isHiddenInScene: Boolean
            get() = hiddenByCameraInsideAlpha || hiddenByOcclusion

        /** Companion blended entity for mixed-face world objects (`0` when unsplit). */
        var blendEntity: Int = 0

        /** Face indices currently attached to [entity]. */
        var primaryFaceIndices: IntArray = IntArray(faces.size) { it }

        /** Face indices currently attached to [blendEntity] (empty when unsplit). */
        var blendFaceIndices: IntArray = IntArray(0)

        /** Most recently resolved Filament [MaterialInstance] per face index. */
        val faceMaterials: Array<MaterialInstance?> = arrayOfNulls(faces.size)

        /** Cached local-space AABB applied to both [entity] and [blendEntity] on rebuilds. */
        var localBoundingBox: Box = Box(0f, 0f, 0f, localHalfExtents.x, localHalfExtents.y, localHalfExtents.z)

        /**
         * Lazily allocated per-face cache of the last UV transform
         * `[repeatU, repeatV, offsetU, offsetV, rotation]` uploaded to Filament
         * (`faces.size * TextureAnimParams.UV_SCRATCH_SIZE`, initialized to `Float.NaN`).
         * Stays `null` for non-animated prims so they incur zero extra memory overhead.
         */
        var appliedTexAnimUv: FloatArray? = null

        fun ensureAppliedTexAnimUv(): FloatArray {
            appliedTexAnimUv?.let { return it }
            return FilamentTextureAnimStepper.createAppliedUvCache(faces.size).also {
                appliedTexAnimUv = it
            }
        }

        fun invalidateTexAnimUv(faceIndex: Int) {
            FilamentTextureAnimStepper.invalidateFace(appliedTexAnimUv, faceIndex)
        }

        /** True after [refreshTextures] has completed for this object as a static singleton fallback. */
        var staticSingletonSynced: Boolean = false

        /** Value of `renderDebugFilter.highlightTransparent` active on the last static singleton refresh. */
        var lastSingletonHighlightTransparent: Boolean = false
    }

    internal val drawn = HashMap<Long, Drawn>()
    internal val ownedDrawnGeometryTracker = OwnedDrawnGeometryTracker()
    internal val staticInstancePool = StaticInstancePool()
    internal val preparedStaticCandidateCache = PreparedStaticCandidateCache<CachedPreparedStaticCandidate>()
    internal val visibleStaticCandidateIds = HashSet<Long>()
    internal val deferredPooledStaticIds = HashSet<Long>()
    internal var readyAttachmentsVersion: Long = 0L
    internal val scratchTx = FloatArray(16)
    internal val ownerTransformCache = SharedAvatarPoseCoordinator.OwnerTransformCache()
    internal val attachmentTransformScratch = SharedAvatarPoseCoordinator.AttachmentWorldTransformScratch()
    internal val animatedDrawnIds = HashSet<Long>()
    internal val animeshCullRadii = HashMap<Long, Float>()
    private val animeshCullRadiusLookup: (Long) -> Float? = { animeshCullRadii[it] }

    internal fun refreshAnimeshCullRadii(): ((Long) -> Float?)? {
        SharedAvatarPoseCoordinator.populateAnimeshCullRadii(
            animatedIds = animatedDrawnIds,
            outRadii = animeshCullRadii,
            lookupDrawn = { drawn[it] },
            isRiggedAnimesh = { it.isAnimesh && it.riggedSkin != null },
            animeshRootIdOf = { d, localId -> d.animeshRootLocalId ?: localId },
            posedCullRadiusOf = { it.posedCullRadius },
        )
        return if (animeshCullRadii.isEmpty()) null else animeshCullRadiusLookup
    }
    internal val flexDrawnIds = HashSet<Long>()
    internal val flexiScratch = FlexiScratchBuffers()
    internal var flexiFrameCounter = 0L
    internal val texAnimDrawnIds = ArrayList<Long>()
    internal val texAnimUvScratch = FloatArray(TextureAnimParams.UV_SCRATCH_SIZE)
    internal val initialPosedBoundsScratch = FloatArray(MeshSkinner.POSED_BOUNDS_SCRATCH_SIZE)
    internal val cpuSkinRequiredIds = HashSet<Long>()
    internal var hasPendingStreams = false
    internal val framePacing = SharedFramePacingCoordinator(deviceTier = deviceTier)
    internal val frameTelemetry = FramePacingTelemetry(
        gpuDurationSource = FramePerformanceTelemetry.GPU_SOURCE_FILAMENT_SWAPCHAIN_COMPLETION_WALL_TIME,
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
    internal val frameDrawLoad = FilamentDrawLoadAccumulator()
    internal val currentBudget: AdaptiveFrameGovernor.BudgetSnapshot get() = framePacing.currentBudget
    internal val performanceHintController = RenderPerformanceHintController.create(context)
    internal val bgPrepWorker = BackgroundFramePrepWorker(
        threadName = "linkpoint-filament-frame-prep",
        tidProvider = { Process.myTid() },
        onWorkerThreadStarted = { tid -> performanceHintController.registerWorkerThread(tid) },
    )
    internal val geometryWorker = BackgroundGeometryWorker(
        threadName = "linkpoint-filament-geometry",
        maxReadyBytes = BackgroundGeometryWorker.readyBytesCeilingForPool(sharedPool.maxGeometryPoolBytes),
        tidProvider = { Process.myTid() },
        onWorkerThreadStarted = { tid -> performanceHintController.registerWorkerThread(tid) },
    )
    internal val readyFlexGeometry = LinkedHashMap<SharedGeometryKey.Prim, ReadyPackedGeometry>(16, 0.75f, true)
    internal var readyFlexGeometryBytes: Long = 0L
    internal var cachedHeightmapSnapshot: HeightmapSnapshot? = null
    internal var cachedHeightmapSnapshotVersion: Int = -1

    /**
     * Punctual light entities (design §6, E-3 renderer remainder): localId →
     * Filament entity, with the last applied spec per localId so a sync only
     * re-issues what moved (same applied-spec pattern as [Drawn.applied]).
     * A point↔spot flip has no `LightManager.setType`, so it destroys and
     * recreates the entity. Shadow-slot transitions toggle in place via
     * `LightManager.setShadowCaster` and `LightManager.setShadowOptions` —
     * tracked in [appliedLightShadow], [appliedLightShadowMapSize], and
     * [appliedLightShadowContactShadows] beside the spec.
     */
    internal val lightEntities = HashMap<Long, Int>()
    internal val appliedLightSpecs = HashMap<Long, FilamentLightSpec>()
    internal val appliedLightShadow = HashMap<Long, Boolean>()
    internal val appliedLightShadowMapSize = HashMap<Long, Int>()
    internal val appliedLightShadowContactShadows = HashMap<Long, Boolean>()

    /**
     * Light fade state (design §6, E-3 fade): the [NearbyLightFader] holds
     * the viewer's per-light fade times; [appliedLightVisibility] is the
     * last visibility uploaded per entity, so a sync only re-issues the
     * intensity when the fade moved. [lastLightRegionHandle] resets the
     * fader on region change — localIds are per-region, and a reused id
     * must not inherit the old region's fade state.
     */
    internal val lightFader = NearbyLightFader()
    internal val lightSyncGate = LightSyncGate()
    internal val appliedLightVisibility = HashMap<Long, Float>()
    internal val lightCandidatesScratch = ArrayList<LightCandidate>()
    internal val budgetedLightCandidatesScratch = ArrayList<LightCandidate>()
    internal val lightBudgetScratch = LocalLightBudgeter.Scratch()
    internal val sceneCullerScratch = SharedSceneCuller.Scratch()
    internal val fadedLightsScratch = ArrayList<FadedNearbyLight>()
    internal val nearbyLightsScratch = ArrayList<NearbyLight>()
    internal val lightSpecsScratch = ArrayList<FilamentLightSpec>()
    internal val projectorInputsScratch = HashMap<Long, Triple<Quat, Vec3, LightImageParams>>()
    internal val residentProjectorTexturesScratch = HashMap<UUID, GpuTexture>()
    internal val projectorCandidatesScratch = ArrayList<ProjectorCandidate>()
    internal val shadowCandidateSpecsScratch = ArrayList<FilamentLightSpec>()
    internal val previousShadowWinnersScratch = HashSet<Long>()
    internal val lightVisibilityByIdScratch = HashMap<Long, Float>()
    internal val keepLightsScratch = HashSet<Long>()
    internal val staleLightsScratch = ArrayList<Long>()
    internal data class PrimCacheKey(
        val params: PrimParams,
        val mirrorMask: Int,
        val detail: Int = 24,
        val planarKey: PlanarUvCacheKey? = null,
    )
    internal data class MeshCacheKey(
        val assetId: UUID,
        val lod: String,
        val mirrorMask: Int,
        val planarKey: PlanarUvCacheKey? = null,
    )
    internal val legacyBumpCacheLazy = lazy(LazyThreadSafetyMode.NONE) {
        FilamentLegacyBumpCache(
            engine = engine,
            gpuTextures = gpuTextures,
            textureDestroyer = textureDestroyer,
        )
    }
    internal val legacyBumpCache: FilamentLegacyBumpCache by legacyBumpCacheLazy
    internal val splitSpecularPackCache: SplitSpecularPackCache
        get() = sharedPool.splitSpecularPackCache
    internal val splitSpecularGpuCacheLazy = lazy(LazyThreadSafetyMode.NONE) {
        FilamentSplitSpecularCache(
            engine = engine,
            supportsSrgb8A8 = gpuTextures.supportsSrgb8A8,
            textureDestroyer = textureDestroyer,
            maxEntries = lastResolvedBudget.gpuSplitSpecularCacheEntries,
            maxBytes = lastResolvedBudget.gpuSplitSpecularCacheBytes,
            stagingPool = sharedPool.textureStagingPool,
        ).also { cache ->
            cache.onBeforeDestroyTexture = { oldTexture ->
                materials.onBeforeDestroyTexture(
                    oldTexture = oldTexture,
                    replacement = null,
                    replacementRequiresShaderSrgbDecode = false,
                    replacementIsRg8 = false,
                )
                forceSync = true
            }
        }
    }
    internal val splitSpecularGpuCache: FilamentSplitSpecularCache by splitSpecularGpuCacheLazy

    internal fun splitSpecularGpuBytes(): Long = if (splitSpecularGpuCacheLazy.isInitialized()) {
        splitSpecularGpuCache.estimatedGpuBytes
    } else {
        0L
    }

    internal val splitTransmissionThicknessPackCache: SplitTransmissionThicknessPackCache
        get() = sharedPool.splitTransmissionThicknessPackCache
    internal val splitTransmissionThicknessGpuCacheLazy = lazy(LazyThreadSafetyMode.NONE) {
        FilamentSplitTransmissionThicknessCache(
            engine = engine,
            textureDestroyer = textureDestroyer,
            maxEntries = lastResolvedBudget.gpuSplitTransmissionThicknessCacheEntries,
            maxBytes = lastResolvedBudget.gpuSplitTransmissionThicknessCacheBytes,
            stagingPool = sharedPool.textureStagingPool,
        ).also { cache ->
            cache.onBeforeDestroyTexture = { oldTexture ->
                materials.onBeforeDestroyTexture(
                    oldTexture = oldTexture,
                    replacement = null,
                    replacementRequiresShaderSrgbDecode = false,
                    replacementIsRg8 = false,
                )
                forceSync = true
            }
        }
    }
    internal val splitTransmissionThicknessGpuCache: FilamentSplitTransmissionThicknessCache
        by splitTransmissionThicknessGpuCacheLazy

    internal fun splitTransmissionThicknessGpuBytes(): Long = if (splitTransmissionThicknessGpuCacheLazy.isInitialized()) {
        splitTransmissionThicknessGpuCache.estimatedGpuBytes
    } else {
        0L
    }

    internal fun totalTrackedGpuTextureBytes(): Long = computeTrackedGpuTextureBytes(
        textureBytesUsed = gpuTextures.textureBytesUsed,
        mediaTextureBytesUsed = gpuTextures.mediaTextureBytesUsed,
        splitSpecularBytes = splitSpecularGpuBytes(),
        splitTransmissionThicknessBytes = splitTransmissionThicknessGpuBytes(),
        terrainTextureBytes = terrain.estimatedGpuTextureBytes,
    )

    internal data class FilamentTransmissionThicknessBinding(
        val texture: Texture,
        val isPreviewMip: Boolean,
    )

    internal data class FilamentSpecularBinding(
        val texture: Texture,
        val requiresShaderSrgbDecode: Boolean,
        val isPreviewMip: Boolean,
    )

    internal var lastLightRegionHandle = 0L
    internal val pendingTrim = PendingTrimSignal()
    internal val pendingBudget = PendingBudgetSignal()
    internal val pendingDeviceTier = PendingDeviceTierSignal()
    internal val pendingGpuCacheFlush = PendingGpuCacheFlushSignal()
    internal val trimDispatcher = RenderThreadTrimDispatcher(
        pendingTrim = pendingTrim,
        mainHandler = mainHandler,
        isStarted = { started },
        isDestroyed = { destroyed },
        onDrainStopped = { drainPendingTrim(fromStoppedHandler = true) },
    )
    internal val primCache = BoundedGpuGeometryCache<PrimCacheKey, GpuFace>(
        maxEntries = memoryBudgetProfile.gpuPrimCacheEntries,
        maxEstimatedBytes = memoryBudgetProfile.gpuPrimCacheBytes,
        estimateFaceBytes = GpuFace::estimatedGpuBytes,
    )
    internal val foliageCache = BoundedGpuGeometryCache<SharedGeometryKey.Foliage, GpuFace>(
        maxEntries = memoryBudgetProfile.gpuFoliageCacheEntries,
        maxEstimatedBytes = memoryBudgetProfile.gpuFoliageCacheBytes,
        estimateFaceBytes = GpuFace::estimatedGpuBytes,
    )
    internal val meshCache = BoundedGpuGeometryCache<MeshCacheKey, GpuFace>(
        maxEntries = memoryBudgetProfile.gpuMeshCacheEntries,
        maxEstimatedBytes = memoryBudgetProfile.gpuMeshCacheBytes,
        estimateFaceBytes = GpuFace::estimatedGpuBytes,
    )
    internal val riggedCompactedActiveJoints = HashMap<RiggedMeshCacheKey, IntArray>()
    internal val riggedCompactedJointBounds = HashMap<RiggedMeshCacheKey, MeshSkinner.JointBounds>()
    internal val sharedAvatarMorphTargetBufferCache = SharedMorphTargetBufferCache<MorphTargetBuffer>()
    internal val riggedMeshCache = BoundedGpuGeometryCache<RiggedMeshCacheKey, GpuFace>(
        maxEntries = memoryBudgetProfile.gpuRiggedMeshCacheEntries,
        maxEstimatedBytes = memoryBudgetProfile.gpuRiggedMeshCacheBytes,
        onEvictKey = { key ->
            val _ = riggedCompactedActiveJoints.remove(key)
            val _ = riggedCompactedJointBounds.remove(key)
            if (key.assetId == SharedGeometryKey.RiggedMesh.AVATAR_BODY_MESH_ASSET_ID) {
                val _ = sharedAvatarMorphTargetBufferCache.evict()
            }
        },
        estimateFaceBytes = GpuFace::estimatedGpuBytes,
    )
    internal val sculptCache = BoundedGpuGeometryCache<SharedGeometryKey.Sculpt, GpuFace>(
        maxEntries = memoryBudgetProfile.gpuSculptCacheEntries,
        maxEstimatedBytes = memoryBudgetProfile.gpuSculptCacheBytes,
        estimateFaceBytes = GpuFace::estimatedGpuBytes,
    )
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

    internal val environmentRenderer = EnvironmentRenderer(
        engine = engine,
        scene = scene,
        materials = materials,
        gpuTextures = gpuTextures,
        textureDestroyer = textureDestroyer,
        deviceTier = deviceTier,
    )
    internal val causticsTintScratch = FloatArray(3)
    internal val weatherRenderer = WeatherRenderer(engine, scene, materials, deviceTier = deviceTier)
    internal var studioSkybox: Skybox? = null
    internal var appliedStudioBackdrop: StudioBackdropMode = StudioBackdropMode.WORLD
    internal var appliedTransparentPassthrough: Boolean = false
    internal var appliedArCoreBackdrop: Boolean = false
    internal var appliedWindowSwapChainFlags: Long = SwapChainFlags.CONFIG_DEFAULT
    internal var studioLightEntity: Int? = null
    internal val _studioLightThermalCapActive = MutableStateFlow(false)
    override val studioLightThermalCapActive: StateFlow<Boolean> =
        _studioLightThermalCapActive.asStateFlow()
    internal val _liveDofFocusDistanceMeters = MutableStateFlow(CinematicLookSettings.DEFAULT.dofFocusDistanceMeters)
    override val liveDofFocusDistanceMeters: StateFlow<Float> =
        _liveDofFocusDistanceMeters.asStateFlow()
    internal val neutralFallbackColorGrading: ColorGrading = ColorGrading.Builder()
        .toneMapper(ToneMapper.Generic())
        .build(engine)
    internal var appliedColorGrading: ColorGrading? = null
    internal var appliedColorGradingKey: WorldRenderOptimization.ColorGradingBuildKey? = null
    internal var lastColorGradingInputChangeNanos: Long? = null
    internal val lookCompareDelegate = WorldLookCompareDelegate(neutralFallbackColorGrading)
    internal var appliedCinematicGrade: ResolvedCinematicGrade? = null
    internal var appliedColorGradingProfile: WorldRenderOptimization.ColorGradingOutputProfile? = null

    // Afterlight-study interior light state (render thread only):
    // dominant-colour bounce tint smoother + eye-adaptation machine,
    // advanced on the ~1/s environment cadence in syncEnvironment.
    internal val bounceLight = BounceLight()
    internal val localProbeAmbiance = LocalReflectionProbeAmbiance()
    internal val adaptiveExposure = AdaptiveExposure()
    internal var adaptiveExposureEv: Float = 0f
    internal var appliedDofEnabled: Boolean = false
    internal var appliedDofFocusDistanceMeters: Float = Float.NaN
    internal var appliedDofInitialized: Boolean = false
    internal var appliedDofPlan: FilamentDepthOfFieldPlan? = null
    internal var appliedVignettePlan: FilamentVignettePlan? = null
    internal var appliedPostProcessingEnabled: Boolean? = null
    internal var appliedCameraExposurePlan: FilamentCameraExposurePlan? = null
    internal var lastInteriorSyncNanos: Long = 0L
    internal var lastWeatherShelterCheckNs: Long = 0L
    internal var cachedWeatherSheltered: Boolean = false
    internal var appliedLightningBoost: Float = 0f
    internal var appliedSunIntensity: Float = SUN_INTENSITY

    /**
     * Killer Frost water prims (studio-plan water prims, Phase 5 track,
     * steps (c)+(d)): draws the surface water for marked prims and owns
     * their entities; the prims' own faces are hidden in [refreshTextures]
     * via [waterHiddenLocalIds]. Synced from [syncObjects].
     */
    internal val waterPrimRenderer = WaterPrimRenderer(engine, scene, materials, gpuTextures)

    /**
     * The refraction screen-sample pass (studio-plan water prims, Phase 5
     * track, step (c)+(d)): renders the scene without water into a half-res
     * offscreen target for water.mat to sample later. Resized in
     * [surfaceChanged], rendered in [doFrame] before the main view, destroyed
     * in [destroy]. water.mat samples it with the resolved R/D/P offset
     * (see [app.linkpoint.core.scene.WaterPrimRefraction]); the texture is
     * bound in [syncEnvironment].
     */
    internal val refractionPass = RefractionPass(engine, scene, camera, textureDestroyer = textureDestroyer)
    internal val sceneDepthPass = SceneDepthPass(engine, scene, camera, textureDestroyer = textureDestroyer)
    internal val projectorShadowPass = ProjectorShadowPass(engine, scene, textureDestroyer = textureDestroyer)
    internal val projectorGoboAtlasPass = ProjectorGoboAtlasPass(engine, { materials.ensureProjectorGoboBlitMaterial() }, textureDestroyer)
    internal val cubemapGgxPrefilterPass = CubemapGgxPrefilterPass(
        engine = engine,
        materialProvider = { materials.probeGgxPrefilter },
        textureDestroyer = textureDestroyer,
    )
    internal val localProbeCapturePass = LocalProbeCapturePass(
        engine = engine,
        scene = scene,
        textureDestroyer = textureDestroyer,
        prefilterMaterialProvider = { materials.probeGgxPrefilter },
        sharedPrefilterPass = cubemapGgxPrefilterPass,
    )
    internal val planarMirrorPass = PlanarMirrorPass(
        engine = engine,
        scene = scene,
        textureDestroyer = textureDestroyer,
        gpuMipmapsSupported = gpuMipmapGenerationSupported,
    )
    internal val waterPlanarReflectionPass = WaterPlanarReflectionPass(
        engine = engine,
        scene = scene,
        textureDestroyer = textureDestroyer,
        gpuMipmapsSupported = gpuMipmapGenerationSupported,
    )
    internal var enclosingLocalProbeObj: SimObject? = null
    internal var activeLocalProbes: List<SimObject> = emptyList()
    internal val activeProbeSelectionScratch = ActiveProbeSelectionScratch(LocalProbeCapturePass.MAX_CACHED_PROBES)
    internal val activeBoxProbeSetTracker = ActiveBoxProbeSetTracker(LocalProbeCapturePass.MAX_CACHED_PROBES)
    internal val probeCaptureCandidatesScratch = ArrayList<LocalProbeCaptureScheduler.ProbeCaptureCandidate>(LocalProbeCapturePass.MAX_CACHED_PROBES)
    internal val boundLocalBoxProbeIdsScratch = HashSet<Long>(LocalProbeCapturePass.MAX_CACHED_PROBES * 2)
    internal val localProbeTransformScratch = FloatArray(7)
    internal val objectLocalProbePosScratch = FloatArray(3)
    internal var activeLocalProbeTexture: Texture? = null
    internal var activeLocalProbeSh: FloatArray? = null
    internal var planarMirrorTargetValid: Boolean = false
    internal var planarMirrorWasActive: Boolean = false
    internal var planarMirrorLastLocalId: Long? = null
    internal var planarMirrorLastPose: CameraPose? = null
    internal var planarMirrorFramesSinceRedraw: Int = 0
    internal var planarMirrorLastStructuralVersion: Long = -1L
    internal var planarMirrorLastMatrix: FloatArray? = null
    internal var waterPlanarReflectionTargetValid: Boolean = false
    internal var waterPlanarReflectionWasActive: Boolean = false
    internal var waterPlanarReflectionLastWaterHeight: Float = Float.NaN
    internal var waterPlanarReflectionLastPose: CameraPose? = null
    internal var waterPlanarReflectionFramesSinceRedraw: Int = 0
    internal var waterPlanarReflectionLastStructuralVersion: Long = -1L
    internal var waterPlanarReflectionLastMatrix: FloatArray? = null
    internal var activeBoundProjectors: List<SpotProjector> = emptyList()
    internal var activeProjectorFrustums: List<FrustumCuller> = emptyList()
    internal var activeProjectorShadowSlotSize: Int = ProjectorShadowPass.SHADOW_MAP_SIZE
    internal var projectorShadowEnabledThisFrame: Boolean = false
    internal var projectorShadowTargetValid: Boolean = false
    internal var projectorShadowWasActive: Boolean = false
    internal var projectorShadowLastProjectors: List<SpotProjector> = emptyList()
    internal var projectorShadowFramesSinceRedraw: Int = 0
    internal var projectorShadowLastStructuralVersion: Long = -1L
    internal var projectorShadowSceneMotionDirty: Boolean = false
    internal var projectorShadowAvatarMoved: Boolean = false
    internal val scopedProjectorNativeHandlesScratch = HashSet<Long>()
    internal val boundProjectorIdsScratch = HashSet<Long>()
    internal val boundProjectorTexturesScratch = ArrayList<Texture?>(ProjectorShadowPass.MAX_ATLAS_SLOTS)
    internal val boundProjectorSrgbScratch = ArrayList<Boolean>(ProjectorShadowPass.MAX_ATLAS_SLOTS)

    /**
     * The per-eye refraction passes for the stereoscopic preview (same
     * track): one [RefractionPass] per eye, each rendering the
     * behind-water scene from its eye's pose into its own target at half
     * the eye viewport — so the water in each half of the split screen
     * samples the scene from its own eye instead of the last mono-pass
     * texture. Same scene and camera as the mono pass (the pass reads
     * whatever pose the camera holds when it renders); resized in
     * [surfaceChanged], rendered + bound per eye in [doFrame], destroyed
     * in [destroy]. The cubemap capture has no per-eye pass and keeps
     * sampling the mono texture. Extra memory is two quarter-res
     * targets; the pass render itself is unavoidable — each eye needs
     * its own behind-water scene.
     */
    internal var refractionPassLeft: RefractionPass? = null
    internal var refractionPassRight: RefractionPass? = null
    internal val refractionGuardBandSync = RefractionGuardBandSync()

    internal fun syncRefractionGuardBand(enabled: Boolean) {
        if (refractionGuardBandSync.update(enabled)) {
            monoRefractionTargetValid = false
            leftRefractionTargetValid = false
            rightRefractionTargetValid = false
            sceneDepthTargetValid = false
            sceneDepthLastPose = null
            sceneDepthFramesSinceRedraw = 0
        }
        refractionPass.setGuardBandEnabled(enabled)
        sceneDepthPass.setGuardBandEnabled(enabled)
        refractionPassLeft?.setGuardBandEnabled(enabled)
        refractionPassRight?.setGuardBandEnabled(enabled)
    }

    internal fun ensureStereoRefractionPasses(): Pair<RefractionPass, RefractionPass> {
        val left = refractionPassLeft ?: RefractionPass(
            engine,
            scene,
            camera,
            textureDestroyer = textureDestroyer,
            guardBandEnabled = refractionGuardBandSync.enabled,
        ).also { refractionPassLeft = it }
        val right = refractionPassRight ?: RefractionPass(
            engine,
            scene,
            camera,
            textureDestroyer = textureDestroyer,
            guardBandEnabled = refractionGuardBandSync.enabled,
        ).also { refractionPassRight = it }
        return left to right
    }

    /**
     * Attach a background-prepared optional material on the Filament main thread.
     * Safe to invoke after [destroy] (no-op).
     */
    fun attachOptionalMaterial(name: String, payload: PreparedMaterialPayload): Boolean {
        if (destroyed) return false
        val attached = materials.attachOptionalMaterial(name, payload)
        if (!attached) return false
        when {
            name == "beacon" -> {
                if (beaconEntity != 0 && !beaconUsesCustomFilamat) {
                    val customMi = materials.createBeaconInstance(0.15f, 0.92f, 1.0f, 0.78f)
                    if (customMi != null) {
                        val ri = rm.getInstance(beaconEntity)
                        if (ri != 0) {
                            rm.setMaterialInstanceAt(ri, 0, customMi)
                            beaconMaterial = customMi
                            beaconUsesCustomFilamat = true
                        } else {
                            engine.destroyMaterialInstance(customMi)
                        }
                    }
                }
            }

            name == RenderTierPolicy.MATERIAL_WATER_LIT -> {
                environmentRenderer.onWaterLitMaterialAttached()
                waterPrimRenderer.onWaterLitMaterialAttached()
                lastEnv = 0L
                waterPrimSyncCache.clear()
                sunShadowsDirty = true
                forceSync = true
            }

            WorldRenderOptimization.shouldForceSyncOnOptionalMaterialAttach(name) -> {
                forceSync = true
            }
        }
        return true
    }

    /**
     * Returns optional or tier-deferred materials enabled for [tier] that are not yet loaded on
     * this renderer (used by `WorldScreen` on runtime [DeviceTier] upgrades).
     */
    fun missingMaterialsForTier(tier: DeviceTier): List<String> = if (destroyed) emptyList() else materials.missingMaterialsForTier(tier)

    /**
     * Trigger background Filament shader variant warmup for an attached optional material.
     * Safe to invoke after [destroy] (no-op returning `false`).
     */
    fun warmOptionalMaterialVariant(name: String): Boolean {
        if (destroyed || !shaderVariantWarmupSupported) return false
        val scheduled = materials.warmOptionalVariant(
            name = name,
            handler = mainHandler,
            ssrEnabled = WorldRenderOptimization.resolveEffectiveViewSsrEnabled(
                profileSsrEnabled = appliedQualityPostOptions?.ssrEnabled ?: ssrEnabled,
                usesLowTierLitMaterials = materials.usesLowTierLitMaterials,
            ),
            vsmEnabled = shadowsSupported && appliedViewQualityPlan?.shadowType == FilamentShadowType.PCSS,
            allowShadows = shadowsSupported,
            allowSkinning = gpuSkinningSupported,
            onVariantWarmed = ::onShaderVariantWarmed,
        )
        if (scheduled) {
            syncShaderWarmupStats()
        }
        return scheduled
    }

    /** Cancel any pending background shader variant warmup callbacks on cancellation or disposal. */
    fun cancelPendingMaterialWarmups() {
        materials.cancelPendingWarmups()
    }

    internal fun warmCoreMaterialVariants() {
        if (destroyed || !shaderVariantWarmupSupported) return
        val scheduled = materials.warmCoreVariants(
            handler = mainHandler,
            ssrEnabled = WorldRenderOptimization.resolveEffectiveViewSsrEnabled(
                profileSsrEnabled = appliedQualityPostOptions?.ssrEnabled ?: ssrEnabled,
                usesLowTierLitMaterials = materials.usesLowTierLitMaterials,
            ),
            vsmEnabled = shadowsSupported && appliedViewQualityPlan?.shadowType == FilamentShadowType.PCSS,
            allowTwoPassBlend = isTwoPassBlendAllowed(),
            allowShadows = shadowsSupported,
            allowSkinning = gpuSkinningSupported,
            onVariantWarmed = ::onShaderVariantWarmed,
        )
        if (scheduled > 0) {
            syncShaderWarmupStats()
        }
    }

    internal fun drainSecondaryMaterialWarmupsOnIdleFrame(gpuFallenBehind: Boolean): Int {
        if (destroyed || !shaderVariantWarmupSupported || gpuFallenBehind) return 0
        if (!materials.hasPendingSecondaryWarmups) return 0
        val dispatched = materials.drainSecondaryWarmups()
        if (dispatched > 0) {
            syncShaderWarmupStats()
        }
        return dispatched
    }

    internal fun onShaderVariantWarmed(completed: Int, scheduled: Int) {
        if (destroyed) return
        stats = stats.copy(
            shaderVariantsWarmed = completed,
            shaderVariantsScheduled = scheduled,
        )
    }

    internal fun syncShaderWarmupStats() {
        if (destroyed) return
        stats = stats.copy(
            shaderVariantsWarmed = materials.warmedVariantCount,
            shaderVariantsScheduled = materials.scheduledWarmupCount,
        )
    }

    /** LocalIds whose faces are hidden because the prim is drawn as water (see [syncWaterPrims]). */
    internal var waterHiddenLocalIds: Set<Long> = emptySet()
    internal val waterPrimSyncCache = SharedWaterPrimSyncCache(
        includeDisplacers = true,
        computeUnderwater = true,
    )
    internal val avatarRenderer = AvatarRenderer(engine, animFetcher, sharedPool)
    internal val avatarRevealCoordinator = SharedAvatarRevealCoordinator()
    internal val pendingRiggedAttachmentOwners = HashSet<Long>()

    internal class AvatarSilhouetteOverlay(
        val entity: Int,
        val materialInstance: MaterialInstance,
        val ownsMaterialInstance: Boolean,
        val isGpuSkinned: Boolean,
        val boneCount: Int,
        val appliedHiddenMask: BooleanArray,
        val morphTargetBuffer: MorphTargetBuffer?,
        var appliedPoseRevision: Long = Long.MIN_VALUE,
        var appliedVertexMorphRevision: Long = Long.MIN_VALUE,
    )

    internal val avatarSilhouetteOverlays = HashMap<Long, AvatarSilhouetteOverlay>()
    internal val loadingAvatarSilhouetteMaterials = HashMap<Long, Pair<MaterialInstance, Boolean>>()
    internal val ibl = IndirectLightManager(
        onDiffuseShIrradianceChanged = { sh12 ->
            materials.rebindIblDiffuseSh(sh12)
        },
    )
    internal val reflections = ReflectionsManager(
        Skybox.Builder().color(lighting.sky[0], lighting.sky[1], lighting.sky[2], 1f).build(engine),
        stagingPool = sharedPool.textureStagingPool,
        textureDestroyer = textureDestroyer,
        gpuPrefilterPass = if (gpuMipmapGenerationSupported) cubemapGgxPrefilterPass else null,
        allowGpuPrefilter = gpuMipmapGenerationSupported,
        initialCubemapSize = RenderTierPolicy.forTier(deviceTier).skyCubemapSize,
    )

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

    /**
     * Applied sun shadow state (design §6, E-7): the last shadow options
     * the sun entity was given, and the last `setShadowCaster` value.
     * Both start null so the first [syncEnvironment] applies the options
     * and the toggle once; afterwards the options are re-applied only
     * when they moved past [SUN_SPLIT_APPLY_EPSILON] and the toggle is
     * re-issued only when the enabled state flipped.
     */
    internal var appliedSunShadowOptions: SunShadowOptions? = null
    internal var appliedSunShadowCaster: Boolean? = null
    internal var appliedSunCascades: Int = 0
    internal var appliedSunMaxMapSize: Int = 0
    internal var appliedSunContactShadows: Boolean? = null
    internal var appliedSunShadowFar: Float = Float.NaN
    internal var refractionPassActiveNow: Boolean = false
    internal var monoRefractionTargetValid: Boolean = false
    internal var monoRefractionLastPose: CameraPose? = null
    internal var monoRefractionFramesSinceRedraw: Int = 0
    internal var monoRefractionLastWaterBoundsCount: Int = -1
    internal var sceneDepthTargetValid: Boolean = false
    internal var sceneDepthWasActive: Boolean = false
    internal var sceneDepthLastPose: CameraPose? = null
    internal var sceneDepthFramesSinceRedraw: Int = 0
    internal var leftRefractionTargetValid: Boolean = false
    internal var leftRefractionWasActive: Boolean = false
    internal var leftRefractionLastPose: CameraPose? = null
    internal var leftRefractionFramesSinceRedraw: Int = 0
    internal var rightRefractionTargetValid: Boolean = false
    internal var rightRefractionWasActive: Boolean = false
    internal var rightRefractionLastPose: CameraPose? = null
    internal var rightRefractionFramesSinceRedraw: Int = 0
    internal var stereoRefractionWidth: Int = 0
    internal var stereoRefractionHeight: Int = 0
    internal var appliedPostProcessPlan: FilamentPostProcessPlan? = null
    internal var appliedViewQualityPlan: FilamentViewQualityPlan? = null
    internal var appliedQualityPostOptions: WorldRenderOptimization.QualityPostOptionsProfile? = null
    internal var appliedResolvedTaaOptions: FilamentTaaQualityPlan? = null
    internal var appliedResolvedSsaoOptions: ResolvedWorldViewSsaoOptions? = null
    internal var appliedSsctLightDirection: FloatArray? = null
    internal var appliedViewDithering: FilamentDithering? = null
    internal var appliedUsesLowTierLitMaterials: Boolean = materials.usesLowTierLitMaterials
    internal var appliedQualityPostRequiresPost: Boolean = false
    internal var appliedDynamicResolutionEnabled: Boolean = false
    internal var appliedDynamicResolutionFsrActive: Boolean = false
    internal var appliedBloomEnabled: Boolean = false
    internal var appliedViewFogPlan: FilamentViewFogPlan? = null
    internal var latestEnvSample: EnvSample = session.environment.value.sample(System.currentTimeMillis() / 1000.0)
    internal var latestAuroraFrame: AuroraAtmosphereFrame? = null
    internal var viewportWidth = 1
    internal var viewportHeight = 1
    internal val terrain = TerrainRenderer(
        engine = engine,
        scene = scene,
        materials = materials,
        textures = gpuTextures,
        materialFetcher = materialFetcher,
        textureFetcher = textureFetcherRef,
        deviceTier = deviceTier,
        maxTextureDimension = effectiveTerrainMaxTextureDimension(),
        textureDestroyer = textureDestroyer,
        useLitMaterial = litMaterialSupported,
    )

    internal fun effectiveTerrainMaxTextureDimension(): Int = if (gpuMipmapGenerationSupported) {
        textureFetcherRef.maxDimension
    } else {
        minOf(textureFetcherRef.maxDimension, TERRAIN_PBR_ARRAY_DIMENSION_CONSTRAINED)
    }
    internal class FilamentParticleBatchSlot(
        val textureId: UUID,
        val blendMode: Int,
        val batch: ParticleBatch,
        val materialInstance: MaterialInstance,
        var textureApplied: Boolean = false,
        var boundTexture: Texture? = null,
        var depthBound: Boolean = false,
        var boundDepthTexture: Texture? = null,
    )

    internal val particleBatches = ArrayList<FilamentParticleBatchSlot>()
    internal val particleSceneIrradiance = FloatArray(3) { 1f }
    internal var activeParticleSceneDepthTexture: Texture? = null
    internal var hasActiveParticlesThisFrame: Boolean = false

    internal fun findParticleBatchSlot(textureId: UUID, blendMode: Int): FilamentParticleBatchSlot? {
        for (i in 0 until particleBatches.size) {
            val slot = particleBatches[i]
            if (slot.blendMode == blendMode && slot.textureId == textureId) return slot
        }
        return null
    }

    /** Unified CameraRig driving Orbit, Mouselook, Focus, Free Pan, Bookmarks, and OpenXR Stereo. */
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

    /** OpenXR-ready side-by-side stereo rendering preview (split viewport). */
    @Volatile override var stereoPreviewEnabled: Boolean = false

    @Volatile override var stereoHeadTrackingPaused: Boolean = false

    @Volatile internal var lastStereoEyes: Pair<CameraPose, CameraPose>? = null

    /** Active 3D Area Search beacon rendered as a translucent glowing sky column. */
    @Volatile override var activeBeacon: WorldBeacon? = null

    internal val cubemapCapture = CubemapCaptureCoordinator()
    internal var activeFrameCubemapToken: CubemapCaptureCoordinator.FrameToken = CubemapCaptureCoordinator.FrameToken.NONE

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

    /** Callback invoked on the main thread when the user taps an object or avatar in the 3D world. */
    @Volatile override var onWorldPick: ((PickHit) -> Unit)? = null

    /**
     * True while Build Studio selection is active (Quick-Touch off), keeping `ClickAction.IGNORE`
     * prims selectable and preserving raw attachment targeting.
     */
    @Volatile override var buildModeSelectionActive: Boolean = false

    /** Optional build-mode candidate predicate evaluated during viewport ray picking. */
    @Volatile override var buildPickCandidateFilter: ((SimObject, Vec3) -> Boolean)? = null

    /** Callback invoked on the main thread when a build-mode tap matches only filtered-out objects. */
    @Volatile override var onBuildPickFilteredOut: ((PickHit) -> Unit)? = null

    @Volatile override var onStylusContextMenu: ((PickHit) -> Unit)? = null

    /** When true, viewport touch controller defers single-tap confirmation to detect double-taps. */
    @Volatile override var doubleTapLandEnabled: Boolean = false

    /** Live Shared Media enabled flag synced from `AudioSettings.mediaOn`. */
    @Volatile override var sharedMediaEnabled: Boolean = true

    /** Callback invoked on the main thread when a 3D viewport double-tap resolves to a world position. */
    @Volatile override var onWorldDoubleTap: ((Vec3) -> Unit)? = null

    @Volatile override var onWorldTerrainTap: ((Vec3) -> Unit)? = null

    internal var activeTouchController: ViewportTouchController? = null

    @Volatile
    internal var viewportTouchSuppressed: Boolean = false

    @Volatile internal var viewportHoverSuppressed: Boolean = false

    @Volatile override var onWorldSecondaryPick: ((PickHit) -> Unit)? = null

    internal val _hoveredWorldTarget = MutableStateFlow<ViewportHoverTarget?>(null)
    override val hoveredWorldTarget: StateFlow<ViewportHoverTarget?> = _hoveredWorldTarget.asStateFlow()

    /** Callback invoked on the main thread when the user activates a worn HUD Shared Media face. */
    @Volatile override var onHudMediaPick: ((PickHit) -> Unit)? = null

    /** Callback invoked on the main thread when the user activates a worn HUD prim with a non-touch ClickAction. */
    @Volatile override var onHudClickAction: ((PickHit, Int) -> Unit)? = null

    /** Non-destructive live render visibility filter controlled by the Developer Mode 3D Inspector. */
    @Volatile override var renderDebugFilter: RenderDebugFilter = RenderDebugFilter()
        set(value) {
            if (field != value) {
                field = value
                dynamicResDirty = true
                forceSync = true
                terrain.setVisible(value.showTerrain)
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

    internal val lastVisibleCandidateIds = HashSet<Long>()

    /** When true, taps on the 3D viewport cast a multi-hit diagnostic ray including self avatar & attachments. */
    @Volatile override var diagnosticPickMode: Boolean = false

    internal val projectedLabels = SharedProjectedWorldLabelCoordinator()
    override val projectedWorldLabels: StateFlow<List<ProjectedWorldLabel>> get() = projectedLabels.projectedWorldLabels
    override val projectedScriptErrorBadges: StateFlow<List<ProjectedScriptErrorBadge>> get() = projectedLabels.projectedScriptErrorBadges
    override val projectedLookAtCrosshairs: StateFlow<List<ProjectedLookAtCrosshair>> get() = projectedLabels.projectedLookAtCrosshairs

    internal val gizmoController = ViewportGizmoController(
        scene = session.scene,
        ownLocalIdProvider = { ownLocalId },
        avatarPoseProvider = { avatarRenderer.poseFor(it) },
        heightmapProvider = { session.heightmap },
    )
    override val projectedGizmoState: StateFlow<ProjectedGizmoState> get() = gizmoController.gizmoState

    override fun configureGizmo(config: ViewportGizmoConfig) = gizmoController.configure(config)
    override fun setGizmoCallbacks(callbacks: ViewportGizmoCallbacks?) = gizmoController.setCallbacks(callbacks)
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

    override fun residentBytesForTexture(id: UUID): Long? = gpuTextures.residentBytesForTexture(id)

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

    /** Callback invoked on the main thread with front-to-back diagnostic ray hits when [diagnosticPickMode] is true. */
    @Volatile override var onDiagnosticPick: ((List<DiagnosticPickHit>) -> Unit)? = null

    internal val physicsOverlayRenderer = FilamentPhysicsOverlayRenderer(session, meshes)
    internal var lastAppliedWireframeMode: Boolean = false

    /** Binds either lazy LINES wireframe geometry or standard TRIANGLES geometry to a Filament RenderableManager.Builder. */
    internal fun bindFaceGeometry(
        builder: RenderableManager.Builder,
        primIdx: Int,
        face: GpuFace,
        wireframe: Boolean,
    ) {
        if (wireframe) {
            val wib = face.ensureWireframeIndexBuffer(engine)
            if (wib != null && face.wireframeIndexCount > 0) {
                builder.geometry(primIdx, RenderableManager.PrimitiveType.LINES, face.vb, wib, 0, face.wireframeIndexCount)
                return
            }
        }
        builder.geometry(primIdx, RenderableManager.PrimitiveType.TRIANGLES, face.vb, face.ib, face.indexOffset, face.indexCount)
    }

    /** Releases lazily-allocated wireframe IndexBuffers across all active drawn objects and caches. */
    internal fun evictWireframeIndexBuffers() {
        val activeFaces: MutableSet<GpuFace> = java.util.Collections.newSetFromMap(java.util.IdentityHashMap())
        for (d in drawn.values) {
            activeFaces.addAll(d.faces)
        }
        staticInstancePool.collectActiveFaces(activeFaces)
        for (face in activeFaces) {
            face.destroyWireframeIndexBuffer(engine)
        }
    }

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
        renderDebugFilter = RenderDebugFilter(mouselookSelfVisibility = mouselookPref)
        forceSync = true
    }

    /** Configure GPU texture VRAM cap and unified renderer cache budgets in megabytes. */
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

    /** Configure max avatar complexity (ARC), per-avatar JellyDoll overrides, and friend exemption. */
    override fun setAvatarComplexitySettings(
        maxArc: Int,
        overrides: Map<UUID, AvatarRenderOverride>,
        alwaysShowFriends: Boolean,
        friendIds: Set<UUID>,
    ) {
        avatarRenderer.maxAvatarComplexity = maxArc
        avatarRenderer.avatarOverrides = overrides
        avatarRenderer.alwaysShowFriends = alwaysShowFriends
        avatarRenderer.friendAvatarIds = friendIds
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
        avatarRenderer.griefGuard = coordinator
    }

    override fun setGriefPanicShieldActive(active: Boolean) {
        if (griefPanicShieldActive == active) return
        griefPanicShieldActive = active
        avatarRenderer.forceJellyDollNonSelf = griefPanicShieldActive || safeArrivalOverrideActive
        forceSync = true
    }

    override fun setSafeArrivalOverrideActive(active: Boolean) {
        if (safeArrivalOverrideActive == active) return
        safeArrivalOverrideActive = active
        avatarRenderer.forceJellyDollNonSelf = griefPanicShieldActive || safeArrivalOverrideActive
        forceSync = true
    }

    override fun avatarComplexityOf(avatarId: UUID): AvatarComplexityReport? = avatarRenderer.complexityReportFor(avatarId)

    override var onSelfComplexityUpdated: ((AvatarComplexityReport?) -> Unit)?
        get() = avatarRenderer.onSelfComplexityUpdated
        set(value) {
            avatarRenderer.onSelfComplexityUpdated = value
        }

    override fun selfComplexityReport(): AvatarComplexityReport? = avatarRenderer.selfComplexityReport()

    override var onNearbyComplexityUpdated: ((Map<UUID, AvatarComplexityReport>) -> Unit)?
        get() = avatarRenderer.onNearbyComplexityUpdated
        set(value) {
            avatarRenderer.onNearbyComplexityUpdated = value
        }

    override fun nearbyComplexityReports(): Map<UUID, AvatarComplexityReport> = avatarRenderer.nearbyComplexityReports()

    internal var lastAppliedFov = 60.0
    internal var lastStereoApplied = false
    internal var screenOverlayLayerEnabled = true

    @Volatile internal var lastCameraPose = CameraPose(Vec3(120f, 128f, 32f), Vec3(128f, 128f, 31f), Vec3(0f, 0f, 1f))
    internal val pickingSupport = SharedWorldPickingSupport(
        session.scene,
        meshes,
        sculpts,
        sharedPool,
        lodFactorProvider = { lodFactor },
        animeshPoseProvider = { avatarRenderer.animeshPoseFor(it) },
        avatarPoseProvider = { avatarRenderer.poseFor(it) },
        heightmapProvider = { session.heightmap },
    )
    internal var frustumCuller: FrustumCuller? = null
    internal val freezeFrameClock = FreezeFrameClock()
    internal var lastFreezeRegionHandle: Long = 0L
    internal val elapsedSeconds: Float
        get() = freezeFrameClock.elapsedSeconds
    internal val envTimeSeconds: Float
        get() = freezeFrameClock.envTimeSeconds
    internal var beaconEntity: Int = 0
    internal var lastParcelOverlayVersion: Int = -1
    internal var lastParcelTerrainVersion: Int = -1
    internal var lastParcelShowPropertyLines: Boolean = false
    internal var lastParcelShowLandOwners: Boolean = false
    internal var lastParcelBanLineMode: BanLineMode = BanLineMode.HIDE
    internal var lastParcelAvatarCellX: Int = -1
    internal var lastParcelAvatarCellY: Int = -1
    internal val parcelOverlayEntities = ArrayList<Int>()
    internal val parcelOverlayFaces = ArrayList<GpuFace>()
    internal var beaconFace: GpuFace? = null
    internal var beaconMaterial: MaterialInstance? = null
    internal var beaconUsesCustomFilamat = false
    internal var beaconAddedToScene = false
    internal val categoryBeaconEntities = ArrayList<Int>()
    internal val categoryBeaconInScene = ArrayList<Boolean>()
    internal val categoryBeaconAssignedCategory = ArrayList<BeaconCategory?>()
    internal val categoryBeaconMaterials = java.util.EnumMap<BeaconCategory, MaterialInstance>(BeaconCategory::class.java)
    internal val categoryBeaconCustomFilamat = java.util.EnumMap<BeaconCategory, Boolean>(BeaconCategory::class.java)
    internal val categoryBeaconCollector = CategoryBeaconCollector()

    /** Optional listener notified of camera pose each frame for Ears-at-Camera 3D audio. */
    @Volatile override var onCameraPoseUpdated: ((pose: CameraPose) -> Unit)? = null

    @Volatile override var onSpatialPoseUpdated: ((pose: CameraPose, avatarPos: Vec3) -> Unit)? = null

    /**
     * One-shot callback invoked once after Filament's backend completes the first window frame
     * (via [SwapChain.setFrameCompletedCallback] dispatched on [mainHandler]).
     */
    internal val firstFrameGate = FirstFrameSignalGate()
    var onFirstFrameRendered: (() -> Unit)?
        get() = firstFrameGate.onFirstFrameRendered
        set(value) {
            firstFrameGate.onFirstFrameRendered = value
        }
    internal val directCallbackExecutor: java.util.concurrent.Executor = java.util.concurrent.Executor { it.run() }
    internal val firstFrameCompletedRunnable: Runnable = Runnable {
        if (destroyed) return@Runnable
        val _ = firstFrameGate.onBackendFrameCompleted()
    }
    internal val swapChainFrameCompletedRunnable: Runnable = Runnable {
        if (destroyed) return@Runnable
        val _ = gpuCompletionTracker.onFrameCompleted(System.nanoTime())
        if (!firstFrameGate.hasCompleted) {
            val _ = mainHandler.post(firstFrameCompletedRunnable)
        }
    }
    internal val firstFrameCallbackTracker = FirstFrameSwapChainCallbackTracker<SwapChain>(
        attachCallback = { sc -> sc.setFrameCompletedCallback(directCallbackExecutor, swapChainFrameCompletedRunnable) },
        detachCallback = { sc ->
            sc.setFrameCompletedCallback(null, null)
            gpuCompletionTracker.reset()
        },
        cancelPendingRunnable = { mainHandler.removeCallbacks(firstFrameCompletedRunnable) },
    )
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

    /**
     * False only on software OpenGL ES renderers (SwiftShader/llvmpipe/Android
     * emulator), where Filament's post-processing programs fail to compile and
     * abort the process (FXAA in Publish #645, `blitLow` in Publish #646). The
     * whole post-processing stage, dynamic-resolution upscaling, screen-space
     * refraction, and the HUD's translucent final blit stay off there; Vulkan
     * and real GPUs keep them. Resolved once at construction: the renderer
     * identity cannot change for this engine's life.
     */
    internal val postProcessingSupported: Boolean =
        activeFilamentApi != FilamentBackendApi.OPENGL_ES ||
            RenderBackendProbe.isPostProcessingSupportedOnOpenGlEs(context)

    /**
     * User dynamic-sky IBL toggle, hard-gated off where post-processing cannot
     * run (Publish #650): the reflections cubemap rebuild, its GPU GGX
     * prefilter passes, the local-probe capture, and the custom water
     * refraction pass are all offscreen multi-pass renders through the same
     * translator that wedged the soak at teleport-cycle-1 with shadows,
     * post-processing, and GPU skinning already gated. The flat-colour
     * skybox, ambient/directional lighting, and analytic water paths -- the
     * existing dynamicSkyIbl-off / shadowDetail-0 fallbacks -- stand alone
     * there; Vulkan and real GPUs keep every pass.
     */
    internal val effectiveDynamicSkyIbl: Boolean
        get() = dynamicSkyIbl && postProcessingSupported

    /**
     * False only on software OpenGL ES renderers (SwiftShader/llvmpipe/Android
     * emulator), where Filament's GPU-skinning variant -- first reached through
     * the built-in depth/shadow material, "Filament Default Material" -- exceeds
     * the 256-vector vertex uniform budget and aborts the process
     * (Publish #648). System avatar bodies and rigged meshes then take the
     * existing CPU skinning path, which renders the same posed geometry with
     * no skinning variant in any pass; Vulkan and real GPUs keep GPU skinning.
     * Resolved once at construction, like [postProcessingSupported].
     */
    internal val gpuSkinningSupported: Boolean =
        activeFilamentApi != FilamentBackendApi.OPENGL_ES ||
            RenderBackendProbe.isGpuSkinningSupportedOnOpenGlEs(context)

    /**
     * False only on software OpenGL ES renderers, where `CONFIG_MAX_INSTANCES` uniform arrays can
     * exceed the 256 vertex uniform vector cap; static prims render individually instead.
     */
    internal val staticInstancingSupported: Boolean =
        activeFilamentApi != FilamentBackendApi.OPENGL_ES ||
            RenderBackendProbe.isStaticInstancingSupportedOnOpenGlEs(context)

    /** User GPU-skinning toggle, hard-gated off where the variant cannot compile. */
    internal val effectiveGpuSkinningEnabled: Boolean
        get() = gpuSkinningEnabled && gpuSkinningSupported

    /**
     * False only on software OpenGL ES renderers (SwiftShader/llvmpipe/Android
     * emulator), where Filament shadow mapping -- CSM cascades and spot maps
     * drawn through the built-in depth material, shadow-sampling variants in
     * every lit material, and screen-space contact shadows -- hangs the
     * process under the translator (Publish #649: teleport-cycle-3, then no
     * logcat for 114 s until the instrumentation run was killed). Sun/spot
     * shadow detail resolves to 0 there, the view never enables shadowing,
     * and no renderable casts or receives shadows, so no depth or
     * shadow-sampling variant is ever compiled; Vulkan and real GPUs keep
     * shadows. Resolved once at construction, like [postProcessingSupported].
     */
    internal val shadowsSupported: Boolean =
        activeFilamentApi != FilamentBackendApi.OPENGL_ES ||
            RenderBackendProbe.isShadowsSupportedOnOpenGlEs(context)

    /**
     * False only on software OpenGL ES renderers (SwiftShader/llvmpipe/Android emulator), where
     * eager background `Material.compile(HIGH, ...)` floods Filament's compiler thread with 180+
     * GLSL variant compilations (including `SKINNING` and `SHADOW_RECEIVER` variants) and wedges
     * or aborts the multi-teleport soak. Resolved once at construction, like [shadowsSupported].
     */
    internal val shaderVariantWarmupSupported: Boolean =
        activeFilamentApi != FilamentBackendApi.OPENGL_ES ||
            RenderBackendProbe.isShaderVariantWarmupSupportedOnOpenGlEs(context)

    /** User shadow detail, hard-gated to 0 where shadow mapping cannot run. */
    internal val effectiveShadowDetail: Int
        get() = WorldRenderOptimization.resolveEffectiveShadowDetail(shadowDetail, shadowsSupported)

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

    /** Whether glTF 2.0 PBR materials and PBR terrain layers are active (auto-disabled on Vulkan < 1.2). */
    @Volatile override var pbrMaterialsEnabled: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                forceSync = true
            }
        }

    internal var lastPbrMaterialsEnabled: Boolean = true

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

    @Volatile internal var forceSync: Boolean = false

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

    internal val predictivePreloadCoordinator = SharedPredictivePreloadCoordinator(
        bgPrepWorker, predictivePreloader, session.scene, { session.selfId }, sharedPool,
        textureFetcherRef, { id -> if (pbrMaterialsEnabled) materialFetcher.peek(id) else null },
        maxWarmQueueSize = MAX_PREDICTIVE_WARM_QUEUE,
        useSrgbForColorTextures = true,
    )

    // ---- HUD state (multi-HUD anchored compositor; rendered by [hudRenderer]) ---------------
    internal val hudRenderer = HudRenderer(
        engine = engine,
        session = session,
        meshes = meshes,
        sculpts = sculpts,
        host = this,
        mediaEnabledProvider = { sharedMediaEnabled },
        translucentBlendSupported = postProcessingSupported,
    )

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
        pickAt = hudRenderer::pickAt,
        pickHud = hudRenderer::pickHud,
        onTap = hudRenderer::onTap,
        activateVirtualPrim = hudRenderer::activateVirtualPrim,
        onHudMediaPickProvider = { onHudMediaPick },
        onHudClickActionProvider = { onHudClickAction },
        mediaEnabledProvider = { sharedMediaEnabled },
        cameraModeProvider = { cameraRig.mode },
        showHudsInMouselookProvider = { showHudsInMouselook },
        onHudStateMutated = onHudStateMutated,
    )
    internal val viewportPicker = SharedViewportPickCoordinator(
        threadName = "linkpoint-world-picker",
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
        buildDiagnosticRayTargets = ::buildDiagnosticRayTargetsOnMainThread,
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

    override fun setViewportTouchSuppressed(suppressed: Boolean) = applyViewportTouchSuppressed(suppressed)

    override fun setViewportHoverSuppressed(suppressed: Boolean) = applyViewportHoverSuppressed(suppressed)

    override val visibleHudIds: List<Long> get() = hudControls.visibleHudIds

    internal val effectiveVisibleHudIds: List<Long> get() = hudControls.effectiveVisibleHudIds

    internal fun canShowHuds(): Boolean = hudControls.canShowHud()

    override fun onRlvaRestrictionsChanged() {
        val _ = hudControls.syncHudVisibilityRestrictions()
    }

    internal val hudStateRevision: Long get() = hudControls.hudStateRevision

    /** The HUD currently targeted for Adjust HUD mode, or topmost visible HUD, or null. */
    override val displayedHudId: Long? get() = hudControls.displayedHudId

    /** True while the user explicitly enabled Adjust HUD mode to drag/pinch HUD layout. */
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

    override fun commitHudLoupeTap(xPx: Float, yPx: Float): HudPickHit? = hudControls.commitHudLoupeTap(attachedSurface, viewportWidth, viewportHeight, xPx, yPx)

    /** The active HUD's scale factor (1 = default fit). */
    override val hudScaleFactor: Float get() = hudControls.hudScaleFactor

    /** The active HUD's horizontal pan in view units (feeds HUD y). */
    override val hudOffsetX: Float get() = hudControls.hudOffsetX

    /** The active HUD's vertical pan in view units (feeds HUD z). */
    override val hudOffsetY: Float get() = hudControls.hudOffsetY

    /** The worn HUDs the menu offers, refreshed on the object sync cadence. */
    override val wornHuds: List<HudOption> get() = hudControls.wornHuds

    override fun hudTransformFor(id: Long): HudLayoutTransform = hudControls.hudTransformFor(id)
    override fun hudLayoutSnapshots(): Map<Long, HudLayoutTransform> = hudControls.hudLayoutSnapshots()

    /**
     * Display [id] (null hides all HUDs). Preserves per-HUD saved offsets and scale.
     */
    override fun selectHud(id: Long?) = hudControls.selectHud(id)

    override fun setHudVisible(id: Long, visible: Boolean) = hudControls.setHudVisible(id, visible)

    override fun toggleHudVisibility(id: Long) = hudControls.toggleHudVisibility(id)

    override fun bringHudToFront(id: Long): Boolean = hudControls.bringHudToFront(id)

    override fun showAllHuds() = hudControls.showAllHuds()

    override fun hideAllHuds() = hudControls.hideAllHuds()

    override fun suppressAllHudsTemporarily(): MultiHudState.HudVisibilitySnapshot = hudControls.suppressAllHudsTemporarily()

    override fun restoreTemporaryHudSuppression(snapshot: MultiHudState.HudVisibilitySnapshot) = hudControls.restoreTemporaryHudSuppression(snapshot)

    override fun startEditingHud(id: Long) = hudControls.startEditingHud(id)

    /** Single-pointer HUD scale adjustment (`+` / `-` buttons on `WorldScreen`). */
    override fun adjustHudScale(delta: Float) = hudControls.adjustHudScale(delta)

    /** Single-pointer HUD pan adjustment in view units. */
    override fun nudgeHudOffset(deltaX: Float, deltaY: Float) = hudControls.nudgeHudOffset(deltaX, deltaY)

    override fun nudgeCameraPitch(deltaRadians: Float) = hudDelegate.nudgeCameraPitch(deltaRadians)

    /** Activate the currently accessibility-focused HUD prim or a HUD prim under the viewport center. */
    override fun activateFocusedHudPrim(): Boolean = hudControls.activateFocusedHudPrim()

    internal fun notifyHudVirtualNodesChanged() {
        attachedSurface?.invalidateVirtualNodes()
    }

    /** Reset active HUD scale and pan offsets to default anchored fit. */
    override fun resetHudLayout() = hudControls.resetHudLayout()

    override fun setGlobalHudLayout(
        globalScale: Float,
        paddingH: Float,
        paddingTop: Float,
        paddingBottom: Float,
    ) = hudDelegate.setGlobalHudLayout(globalScale, paddingH, paddingTop, paddingBottom)
    override fun restoreHudLayout(
        displayedHudId: Long?,
        scaleFactor: Float,
        offsetX: Float,
        offsetY: Float,
        visibleHudIds: List<Long>,
        layouts: Map<Long, HudLayoutTransform>,
        knownWornHudIds: List<Long>,
    ) = hudDelegate.restoreHudLayout(displayedHudId, scaleFactor, offsetX, offsetY, visibleHudIds, layouts, knownWornHudIds)

    /**
     * Worn-HUD discovery: our own avatar's children whose attachment point is a HUD point,
     * minus the ones whose name starts with '#' (the worn-but-hidden convention). All newly
     * worn non-hidden HUDs auto-display at their AttachmentPoint anchors, and detached HUDs
     * are removed from the visible set automatically.
     */
    internal fun updateWornHuds() = hudControls.updateWornHuds(ownLocalId)

    internal val displayPowerMonitor = DevicePowerDisplayMonitor(context)

    @Volatile internal var vsyncDirty: Boolean = true
    internal val appliedThermalTier: ThermalHeadroomTier get() = framePacing.appliedThermalTier
    internal val effectiveBatterySaver: Boolean get() = framePacing.effectiveBatterySaver
    internal var appliedPostFxCapped: Boolean = false
    internal var appliedCubemapCaptureActive: Boolean = false
    internal var lastBudgetAllowSecondaryMaps: Boolean = true
    internal var sunShadowsDirty: Boolean = false

    internal class HdrCaptureGpuResources(
        val colorTexture: Texture,
        val depthTexture: Texture,
        val renderTarget: RenderTarget,
        val hdrView: View,
    ) : HdrCaptureResourceHandle {
        private val releaseGuard = HdrCaptureReleaseGuard()

        override val isReleased: Boolean
            get() = releaseGuard.isReleased

        override fun markAbandoned() {
            releaseGuard.markAbandoned()
        }

        fun release(engine: Engine, textureDestroyer: FilamentTextureDestroyer) {
            val _ = releaseGuard.releaseOnce {
                val _ = runCatching { engine.destroyView(hdrView) }
                val _ = runCatching { engine.destroyRenderTarget(renderTarget) }
                textureDestroyer.enqueue(colorTexture)
                textureDestroyer.enqueue(depthTexture)
            }
        }
    }

    internal class PendingHdrCaptureRequest(
        val maxEdgePx: Int,
        private val onComplete: (HdrLinearFrame?) -> Unit,
    ) {
        val cancelled = AtomicBoolean(false)
        private val completed = AtomicBoolean(false)

        fun finish(frame: HdrLinearFrame?) {
            if (completed.compareAndSet(false, true)) {
                onComplete(frame)
            }
        }
    }

    internal val pendingHdrCapture = AtomicReference<PendingHdrCaptureRequest?>(null)
    internal val inFlightHdrResources = HdrCaptureResourceTracker<HdrCaptureGpuResources>()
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
    internal fun executeOffscreenHdrCapturePass(
        request: PendingHdrCaptureRequest,
        srcW: Int,
        srcH: Int,
    ) = hudDelegate.executeOffscreenHdrCapturePass(request, srcW, srcH)
    internal fun effectiveDrawDistanceMeters(): Float = hudDelegate.effectiveDrawDistanceMeters()

    @Volatile internal var lastEffectiveMaxAvatarComplexity: Int = Int.MIN_VALUE

    internal fun effectiveMaxDrawnObjects(): Int = hudDelegate.effectiveMaxDrawnObjects()
    internal fun effectiveMaxAvatarComplexity(): Int = hudDelegate.effectiveMaxAvatarComplexity()
    internal fun currentGraphicsQualitySnapshot(): GraphicsQualitySnapshot = hudDelegate.currentGraphicsQualitySnapshot()
    internal fun currentGraphicsPreset(): GraphicsPreset = GraphicsPreset.byLevel(
        WorldRenderOptimization.nearestPresetLevel(currentGraphicsQualitySnapshot()),
    )

    internal fun resolveEffectsBudget(): ResolvedEffectsBudget = hudDelegate.resolveEffectsBudget()
    internal fun isEffectiveStereoPreviewActive(width: Int = viewportWidth): Boolean = hudDelegate.isEffectiveStereoPreviewActive(width)
    internal fun currentPowerLoadPolicy(): FilamentPowerLoadPolicy = hudDelegate.currentPowerLoadPolicy()
    internal fun releaseRefractionTargets() = hudDelegate.releaseRefractionTargets()
    internal fun releaseStereoRefractionTargets() = hudDelegate.releaseStereoRefractionTargets()
    internal fun releaseSceneDepthTarget() = hudDelegate.releaseSceneDepthTarget()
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

    @Volatile internal var started = false
    internal var aspect = 1.0

    internal val sharedTexturePooledListener: (UUID, app.linkpoint.viewer.world.shared.SharedTextureEntry) -> Unit = { id, _ ->
        if (!destroyed && sharedPool.textureStreamer.isVisibleTrack(id)) {
            forceSync = true
        }
    }

    init {
        view.scene = scene
        view.camera = camera
        // A View shows only layer 0 by default — water entities live on layer 1,
        // planar mirror prims live on layer 2, non-shadow-casting effects/translucent
        // prims live on layer 3, and mono screen-space overlays (god rays) live on
        // layer 4, so opt the main View into all four (see WaterRenderLayers).
        view.setLayerEnabled(WaterRenderLayers.WATER_LAYER, true)
        view.setLayerEnabled(WaterRenderLayers.MIRROR_LAYER, true)
        view.setLayerEnabled(WaterRenderLayers.NON_CASTER_LAYER, true)
        view.setLayerEnabled(WaterRenderLayers.SCREEN_OVERLAY_LAYER, true)
        view.shadowType = View.ShadowType.PCF
        view.isShadowingEnabled = sunShadowsEnabled(effectiveShadowDetail)
        view.colorGrading = neutralFallbackColorGrading
        view.isPostProcessingEnabled = postProcessingSupported
        frameTelemetry.setGpuDurationSource(
            resolveFilamentGpuDurationSource(shouldUseNativeFirstFrameCallback(postProcessingSupported)),
        )
        val initialPowerPolicy = currentPowerLoadPolicy()
        view.isScreenSpaceRefractionEnabled = FilamentRenderPolicy.resolveScreenSpaceRefractionEnabled(
            postProcessingSupported = postProcessingSupported,
            deviceTier = deviceTier,
            batterySaverEnabled = initialPowerPolicy.batterySaverEnabled,
            thermalThrottling = initialPowerPolicy.thermalThrottling,
            conserveMode = initialPowerPolicy.conserveMode,
            hasRefractiveMaterials = true,
        )
        view.antiAliasing = if (postProcessingSupported) View.AntiAliasing.FXAA else View.AntiAliasing.NONE
        view.dithering = if (postProcessingSupported && RenderTierPolicy.forTier(deviceTier).dithering == FilamentDithering.TEMPORAL) {
            View.Dithering.TEMPORAL
        } else {
            View.Dithering.NONE
        }
        scene.skybox = reflections.activeSkybox
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(lighting.lightColor[0], lighting.lightColor[1], lighting.lightColor[2])
            .intensity(SUN_INTENSITY)
            .direction(-lighting.lightDir[0], -lighting.lightDir[1], -lighting.lightDir[2])
            // Shadowless at build: the first syncEnvironment applies the
            // Filament CSM options (design §6, E-7, [syncSunShadows]) once
            // the viewport is known, and toggles the caster with
            // setShadowCaster whenever the detail level flips.
            .castShadows(false)
            .build(engine, sunEntity)
        scene.addEntity(sunEntity)
        gpuTextures.collectActiveTextureIds = ::collectActiveTextureIds
        gpuTextures.onBeforeDestroyTexture = { textureId, oldTexture, replacement, replacementRequiresShaderSrgbDecode, replacementIsRg8 ->
            materials.onBeforeDestroyTexture(oldTexture, replacement, replacementRequiresShaderSrgbDecode, replacementIsRg8)
            environmentRenderer.onBeforeDestroyTexture(oldTexture, replacement, replacementRequiresShaderSrgbDecode)
            waterPrimRenderer.onBeforeDestroyTexture(oldTexture, replacement)
            terrain.onBeforeDestroyTexture(oldTexture, replacement)
            rebindParticleBatchTexture(oldTexture, replacement, replacementRequiresShaderSrgbDecode)
            if (replacement == null) {
                invalidateEvictedTexture(textureId)
                if (activeBoundProjectors.any { it.texture == textureId }) {
                    lightSyncGate.invalidate()
                }
            }
        }
        sharedPool.textureStreamer.onTexturePooled = sharedTexturePooledListener
        syncDynamicResolution()
        syncVSyncAndDisplayInfo()
        syncCameraExposure()
        syncGlow()
        syncQualityPostOptions()
        warmCoreMaterialVariants()
    }

    internal fun syncDynamicResolution() = hudDelegate.syncDynamicResolution()
    internal fun syncVSyncAndDisplayInfo() = hudDelegate.syncVSyncAndDisplayInfo()
    internal fun applySurfaceFrameRate(surface: Surface?, decision: VSyncDecision) = surfaceFrameRateApplier.apply(surface, decision)

    internal fun drawnBoundRadius(d: Drawn, isAvatarOrAnimesh: Boolean = false): Float = hudDelegate.drawnBoundRadius(d, isAvatarOrAnimesh)
    internal fun anyProjectorFrustumIntersects(
        cx: Float,
        cy: Float,
        cz: Float,
        radius: Float,
    ): Boolean = hudDelegate.anyProjectorFrustumIntersects(cx, cy, cz, radius)
    internal fun markProjectorShadowDirtyIfInFrustum(
        cx: Float,
        cy: Float,
        cz: Float,
        radius: Float,
        isAvatar: Boolean,
    ) = hudDelegate.markProjectorShadowDirtyIfInFrustum(cx, cy, cz, radius, isAvatar)
    internal fun applyTransformAndMarkProjectorShadow(
        d: Drawn,
        px: Float,
        py: Float,
        pz: Float,
        qx: Float,
        qy: Float,
        qz: Float,
        qw: Float,
        sx: Float,
        sy: Float,
        sz: Float,
        isAvatar: Boolean,
        isAvatarOrAnimeshBounds: Boolean = isAvatar,
    ) = hudDelegate.applyTransformAndMarkProjectorShadow(d, px, py, pz, qx, qy, qz, qw, sx, sy, sz, isAvatar, isAvatarOrAnimeshBounds)
    internal fun collectScopedProjectorNativeHandles(
        projectors: List<SpotProjector>,
        out: MutableSet<Long>,
    ) = hudDelegate.collectScopedProjectorNativeHandles(projectors, out)
    // ---- surface and frame loop ---------------------------------------------------------------

    @Volatile internal var attachedSurface: WorldSurfaceView? = null

    override fun attach(sv: WorldSurfaceView) = frameLoopDelegate.attach(sv)
    override fun cancelActiveTouchGestures() = frameLoopDelegate.cancelActiveTouchGestures()
    override fun clearViewportHover() = frameLoopDelegate.clearViewportHover()
    internal fun dispatchViewportTap(hostView: android.view.View, tapX: Float, tapY: Float): Boolean = viewportPicker.dispatchViewportTap(hostView, tapX, tapY)

    internal fun dispatchViewportDoubleTap(hostView: android.view.View, tapX: Float, tapY: Float): Boolean = viewportPicker.dispatchViewportDoubleTap(hostView, tapX, tapY)

    override val supportsExternalPresentationDisplay: Boolean = true

    override val supportsCameraPassthrough: Boolean
        get() = postProcessingSupported

    /**
     * ARCore 6DoF in-Filament passthrough runs on both hardware Vulkan and hardware OpenGL ES
     * backends via a lazily-created offscreen EGL 1.4 context and [android.hardware.HardwareBuffer]
     * ring bridged into Filament's external [com.google.android.filament.Stream]. Software OpenGL
     * ES (`!postProcessingSupported`) falls back to 2D CameraX.
     */
    internal val arCorePassthroughSupported: Boolean
        get() = postProcessingSupported

    override val supportsArCorePassthrough: Boolean
        get() = arCorePassthroughSupported

    @Volatile override var onCameraPassthroughRecenter: (() -> Unit)? = null

    @Volatile override var onArCoreTrackingStatusChanged: ((ArCoreTrackingStatus) -> Unit)? = null

    @Volatile override var onArCoreSessionError: ((String) -> Unit)? = null

    @Volatile internal var arCorePassthroughRequested: Boolean = false

    @Volatile internal var arCoreLiveLightMatchRequested: Boolean = false

    @Volatile internal var arCoreResetAnchorRequested: Boolean = false

    @Volatile internal var pendingArCoreTapX: Float = Float.NaN

    @Volatile internal var pendingArCoreTapY: Float = Float.NaN
    internal var arCoreEglBridge: ArCoreEglFrameBridge? = null
    internal var arCoreSceneLayer: ArCoreFilamentSceneLayer? = null
    internal var arCoreSessionActive: Boolean = false
    internal var arCoreConsecutiveTransferErrors: Int = 0
    internal var arCoreCustomProjection: DoubleArray? = null
    internal var arCoreLightingOverrideActive: Boolean = false
    internal var lastReportedArCoreTracking: ArCoreTrackingStatus = ArCoreTrackingStatus.INACTIVE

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
    internal fun syncMonoOffscreenTargetSize(width: Int, height: Int) = frameLoopDelegate.syncMonoOffscreenTargetSize(width, height)
    internal fun recomputeDrawnLoadMetrics() = frameLoopDelegate.recomputeDrawnLoadMetrics()
    internal fun estimateShadowAndPassBufferBytes(): Long = frameLoopDelegate.estimateShadowAndPassBufferBytes()
    override fun start() = frameLoopDelegate.start()
    override fun stop() = frameLoopDelegate.stop()

    @Volatile internal var destroyed = false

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

    internal fun recordAndSkipFrame(
        frameTimeNanos: Long,
        hint: Renderer.SkipFrameHint,
    ) = frameLoopDelegate.recordAndSkipFrame(frameTimeNanos, hint)
    override fun surfaceCreated(holder: SurfaceHolder) = frameLoopDelegate.surfaceCreated(holder)
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = frameLoopDelegate.surfaceChanged(holder, format, width, height)
    override fun surfaceDestroyed(holder: SurfaceHolder) = frameLoopDelegate.surfaceDestroyed(holder)

    @SuppressLint("UseKtx")
    override fun doFrame(frameTimeNanos: Long) = frameLoopDelegate.doFrame(frameTimeNanos)
    // ---- per-frame update ---------------------------------------------------------------------

    internal val externalSurfaceCallback = object : SurfaceHolder.Callback {
        override fun surfaceCreated(holder: SurfaceHolder) {
            if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, externalSurfaceView?.holder)) return
            if (holder.surface.isValid) {
                lastBackgroundWarmupNanos = 0L
                framePacing.resetPresentedTimestamp()
                externalDisplayMirrorPacer.reset()
                var creationFailed = false
                val _ = swapChainCoordinator.onExternalSurfaceCreated {
                    createSwapChainGuarded(
                        isDestroyed = destroyed || externalSurfaceView?.holder !== holder,
                        isSurfaceValid = holder.surface.isValid,
                        create = {
                            engine.createSwapChain(holder.surface, SwapChainFlags.CONFIG_DEFAULT)
                        },
                        onFailure = { t ->
                            creationFailed = true
                            android.util.Log.w("WorldRenderer", "Failed to create external Filament SwapChain", t)
                            externalViewportWidth = 0
                            externalViewportHeight = 0
                            onExternalSurfaceReadyChanged?.invoke(false, 0, 0)
                        },
                    )
                }
                val hasExternalSwapChainOrPending =
                    swapChainCoordinator.externalSwapChain != null || swapChainCoordinator.hasPendingExternalCreate
                if (creationFailed || !hasExternalSwapChainOrPending) return
                val sv = externalSurfaceView
                if (sv != null && sv.width > 0 && sv.height > 0) {
                    externalViewportWidth = sv.width
                    externalViewportHeight = sv.height
                }
                if (externalDisplayOnlyMode) {
                    displayPowerMonitor.updateDisplay(externalDisplay ?: sv?.display)
                }
                surfaceFrameRateApplier.reset()
                vsyncDirty = true
                onExternalSurfaceReadyChanged?.invoke(
                    externalViewportWidth > 0 && externalViewportHeight > 0,
                    externalViewportWidth,
                    externalViewportHeight,
                )
            }
        }

        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, externalSurfaceView?.holder)) return
            // A positive resize can follow a failed native creation or deferred hot-unplug.
            // It must not resurrect readiness when this target has no active/queued SwapChain.
            if (!swapChainCoordinator.canAcceptExternalViewport(holder.surface?.isValid == true, width, height)) {
                externalViewportWidth = 0
                externalViewportHeight = 0
                onExternalSurfaceReadyChanged?.invoke(false, 0, 0)
                return
            }
            externalViewportWidth = width
            externalViewportHeight = height
            if (externalDisplayOnlyMode) {
                syncMonoOffscreenTargetSize(width, height)
                displayPowerMonitor.updateDisplay(externalDisplay ?: externalSurfaceView?.display)
            }
            framePacing.resetPresentedTimestamp()
            vsyncDirty = true
            onExternalSurfaceReadyChanged?.invoke(true, width, height)
        }

        override fun surfaceDestroyed(holder: SurfaceHolder) {
            if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, externalSurfaceView?.holder)) return
            externalViewportWidth = 0
            externalViewportHeight = 0
            val _ = swapChainCoordinator.onExternalSurfaceDestroyed()
            externalDisplayMirrorPacer.reset()
            surfaceFrameRateApplier.reset()
            displayPowerMonitor.updateDisplay(attachedSurface?.display)
            val _ = framePacing.resetOnLifecycleTransition(resetRenderedTimestamp = false, resetLoadState = true)
            vsyncDirty = true
            lastAppliedFov = -1.0
            onExternalSurfaceReadyChanged?.invoke(false, 0, 0)
        }
    }

    internal var targetX = 128f
    internal var targetY = 128f
    internal var targetZ = 30f
    internal var lastAvatarEyeHeight: Float = AvatarRig.eyeOffsetZ(AvatarRig.REST_HEIGHT)
    internal val camPos = FloatArray(3)

    /** Cast a picking ray from screen pixel coordinates ([xPx], [yPx]) against the live scene. */
    fun pickAtScreen(xPx: Float, yPx: Float, widthPx: Int = viewportWidth, heightPx: Int = viewportHeight): PickHit? = viewportPicker.pickAtScreen(xPx, yPx, widthPx, heightPx)

    override fun pickAtScreen(xPx: Float, yPx: Float): PickHit? = pickAtScreen(xPx, yPx, viewportWidth, viewportHeight)

    /** Cast a picking ray from screen pixel coordinates ([xPx], [yPx]) against the region heightmap. */
    fun pickTerrainAtScreen(xPx: Float, yPx: Float, widthPx: Int = viewportWidth, heightPx: Int = viewportHeight): Vec3? = viewportPicker.pickTerrainAtScreen(xPx, yPx, widthPx, heightPx)

    override fun pickTerrainAtScreen(xPx: Float, yPx: Float): Vec3? = pickTerrainAtScreen(xPx, yPx, viewportWidth, viewportHeight)

    override fun pickHudLabelAtScreen(xPx: Float, yPx: Float): String? {
        val w = viewportWidth
        val h = viewportHeight
        if (w <= 0 || h <= 0) return null
        val hudHit = hudRenderer.pickAt(xPx, yPx, w, h) ?: return null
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

    /** Cast a picking ray straight through the center reticle (Mouselook / Gamepad interact). */
    override fun pickCenter(): PickHit? = viewportPicker.pickCenter(viewportWidth, viewportHeight, aspect.toFloat())

    /** Cast a diagnostic ray through the active reticle center and deliver hits to [onDiagnosticPick]. */
    override fun pickDiagnosticCenter(): Boolean = viewportPicker.pickDiagnosticCenter(attachedSurface)

    /** Thread-safe check whether [o] renders as a rigged mesh (attachment or Animesh). */
    internal fun isRiggedMeshObject(o: SimObject): Boolean = pickingSupport.isRiggedMeshObject(o)

    /** Thread-safe world transform for picking, resolving bone-anchored and rigged body attachments. */
    internal fun pickTransformForObject(o: SimObject): Pair<Vec3, Quat>? = pickingSupport.pickTransformForObject(o)

    /** Thread-safe CPU triangle faces for exact ray-picking of prims, meshes, sculpts, and rigged attachments. */
    internal fun cpuFacesForPick(o: SimObject, distance: Float): List<MeshFace>? = pickingSupport.cpuFacesForPick(o, distance)

    /** Current world eye position (used by 360-degree panorama cubemap capture). */
    override fun currentEyePosition(): Vec3 = lastCameraPose.eye

    internal fun update(dt: Float, now: Long) = sceneSyncDelegate.update(dt, now)

    @Volatile internal var ownLocalId: Long? = null

    @Volatile internal var mouselookSelfVisibilitySnapshot: MouselookSelfVisibilitySnapshot =
        MouselookSelfVisibilitySnapshot.INACTIVE
    internal var lastSyncedMouselook: Boolean = false

    @Volatile internal var nearbyInteractiveTargets: List<VirtualAccessibilityTarget> = emptyList()
    internal var lastA11yTargetsSyncNs: Long = 0L

    internal fun syncObjects(now: Long, dt: Float = 0f) = sceneSyncDelegate.syncObjects(now, dt)
    internal fun syncWaterPrims(nowMs: Long) = sceneSyncDelegate.syncWaterPrims(nowMs)
    internal fun selectInteractiveTargets(candidates: List<SceneDrawCandidate>): List<VirtualAccessibilityTarget> = avatarEffectsDelegate.selectInteractiveTargets(candidates)
    internal fun interactiveTargetsChanged(
        previous: List<VirtualAccessibilityTarget>,
        next: List<VirtualAccessibilityTarget>,
    ): Boolean = avatarEffectsDelegate.interactiveTargetsChanged(previous, next)
    internal fun buildVirtualAccessibilityNodes(viewWidth: Int, viewHeight: Int): List<VirtualWorldNode> = avatarEffectsDelegate.buildVirtualAccessibilityNodes(viewWidth, viewHeight)
    internal fun handleVirtualNodeClick(node: VirtualWorldNode, viewWidth: Int, viewHeight: Int): Boolean = avatarEffectsDelegate.handleVirtualNodeClick(node, viewWidth, viewHeight)
    internal fun syncAvatarJointOverrides() = avatarEffectsDelegate.syncAvatarJointOverrides()
    internal fun updateAvatarsEveryFrame(dt: Float, now: Long, posesAlreadyUpdated: Boolean = false) = avatarEffectsDelegate.updateAvatarsEveryFrame(dt, now, posesAlreadyUpdated)
    internal fun buildRiggedOrStaticMeshDrawn(
        o: SimObject,
        ownerAvatar: SimObject?,
        animeshRoot: SimObject?,
        sig: Int,
        lod: String,
        dist: Float,
        selfLocalId: Long?,
        castShadows: Boolean,
        isSelfAttachment: Boolean,
        attachmentPointName: String?,
        assetStr: String?,
        geomKind: String,
        onMissingAsset: (UUID) -> Unit,
        pendingSceneAdditions: EntityBatchBuffer? = null,
    ): Drawn? = avatarEffectsDelegate.buildRiggedOrStaticMeshDrawn(o, ownerAvatar, animeshRoot, sig, lod, dist, selfLocalId, castShadows, isSelfAttachment, attachmentPointName, assetStr, geomKind, onMissingAsset, pendingSceneAdditions)
    internal fun stepDynamicEffects(nowNanos: Long) = avatarEffectsDelegate.stepDynamicEffects(nowNanos)
    internal fun setDrawnCastShadows(d: Drawn, castShadows: Boolean) = avatarEffectsDelegate.setDrawnCastShadows(d, castShadows)
    internal fun setDrawnSceneHidden(
        d: Drawn,
        hide: Boolean,
        hideBatch: EntityBatchBuffer? = null,
        showBatch: EntityBatchBuffer? = null,
    ) = avatarEffectsDelegate.setDrawnSceneHidden(d, hide, hideBatch, showBatch)
    internal fun syncBeacon(now: Long) = avatarEffectsDelegate.syncBeacon(now)
    internal fun clearParcelOverlayRenderables() = avatarEffectsDelegate.clearParcelOverlayRenderables()
    internal fun destroyCategoryBeaconResources() = avatarEffectsDelegate.destroyCategoryBeaconResources()
    internal fun syncLights(
        dt: Float,
        shouldSyncNow: Boolean,
        regionHandle: Long = session.region.value?.handle ?: 0L,
    ) = avatarEffectsDelegate.syncLights(dt, shouldSyncNow, regionHandle)
    internal fun clearLightSyncScratch() = avatarEffectsDelegate.clearLightSyncScratch()
    internal fun destroyLightEntity(localId: Long) = avatarEffectsDelegate.destroyLightEntity(localId)
    internal fun signature(
        o: SimObject,
        meshLod: String? = null,
        ownerKey: Long = 0L,
        attachmentPoint: Int = 0,
        animeshRootLocalId: Long = if (o.isAnimesh) o.localId else 0L,
    ): Int = sceneSyncDelegate.signature(o, meshLod, ownerKey, attachmentPoint, animeshRootLocalId)
    internal fun clearReadyFlexGeometry() = sceneSyncDelegate.clearReadyFlexGeometry()
    internal fun uploadCachedMeshFaces(
        assetId: UUID,
        lod: String,
        mask: Int,
        scale: Vec3,
        textures: TextureEntry?,
        rawFaces: List<MeshFace>,
        distanceSq: Float = 0f,
        localId: Long = 0L,
    ): List<GpuFace>? = sceneSyncDelegate.uploadCachedMeshFaces(assetId, lod, mask, scale, textures, rawFaces, distanceSq, localId)

    /** Geometry for an object, or null if it is queued for background tessellation/packing or cannot be drawn yet. */
    internal fun facesFor(o: SimObject, distance: Float, lodOverride: String? = null): List<GpuFace>? = facesForInternal(o, distance, lodOverride, enqueueOnMiss = true)

    internal fun facesForInternal(
        o: SimObject,
        distance: Float,
        lodOverride: String?,
        enqueueOnMiss: Boolean,
    ): List<GpuFace>? = sceneSyncDelegate.facesForInternal(o, distance, lodOverride, enqueueOnMiss)

    /**
     * Bounding-sphere radius of an object for LOD selection: half the length of its scale vector.
     * Trunk choice (design §6, session 235) — the viewer's radius is
     * `getVolume()->mLODScaleBias.scaledVec(getScale()).length()` (`llvovolume.cpp:calcLOD`),
     * whose `mLODScaleBias` the trunk does not model; 0.5·|scale| is the bounding sphere of
     * the scaled unit prim. Avatars never reach here (they draw as prims).
     */
    internal fun meshRadius(o: SimObject): Float = SharedWorldPickingSupport.meshRadius(o)

    /** `RenderVolumeLODFactor` (viewer default 1.0, wired from Settings → Graphics). */
    @Volatile override var lodFactor: Float = WorldRenderOptimization.DEFAULT_LOD_FACTOR
        set(value) {
            val clamped = WorldRenderOptimization.clampLodFactor(value)
            if (field != clamped) {
                field = clamped
                forceSync = true
            }
        }

    /** `RenderAvatarPhysicsLODFactor` (0f..1f, wired from Settings → Graphics → Mesh & Avatars). */
    override var avatarPhysicsDetail: Float
        get() = avatarRenderer.avatarPhysicsDetail
        set(value) {
            avatarRenderer.avatarPhysicsDetail = value
        }

    internal fun faceApp(o: SimObject, f: GpuFace): FaceAppearance? = sceneSyncDelegate.faceApp(o, f)
    internal fun avatarFallbackAppearance(faceIndex: Int): FaceAppearance = sceneSyncDelegate.avatarFallbackAppearance(faceIndex)
    internal fun isLitBlendAllowed(): Boolean = sceneSyncDelegate.isLitBlendAllowed()
    internal fun isLitRefractionAllowed(): Boolean = sceneSyncDelegate.isLitRefractionAllowed()
    internal fun isAvatarSkinSubsurfaceAllowed(masked: Boolean = false): Boolean = sceneSyncDelegate.isAvatarSkinSubsurfaceAllowed(masked)
    internal fun isTwoPassBlendAllowed(litBlendAllowed: Boolean = isLitBlendAllowed()): Boolean = sceneSyncDelegate.isTwoPassBlendAllowed(litBlendAllowed)
    internal fun isBlendShaderPath(path: String): Boolean = WorldRenderOptimization.isBlendShaderPath(path)

    internal fun materialInstanceForFace(d: Drawn, faceIndex: Int): MaterialInstance? = sceneSyncDelegate.materialInstanceForFace(d, faceIndex)
    internal fun applyFaceMaterialInPlace(d: Drawn, faceIndex: Int, mi: MaterialInstance) = sceneSyncDelegate.applyFaceMaterialInPlace(d, faceIndex, mi)
    internal fun syncDrawnSplitRenderables(d: Drawn, o: SimObject, hud: Boolean) = sceneSyncDelegate.syncDrawnSplitRenderables(d, o, hud)
    internal fun hiddenFaceMaterial(pbr: ResolvedPbr? = null): MaterialInstance = sceneSyncDelegate.hiddenFaceMaterial(pbr)
    internal fun instanceForWithLabel(
        o: SimObject,
        f: GpuFace,
        tex: GpuTexture?,
        pbr: ResolvedPbr? = null,
        normalTex: GpuTexture? = null,
        mrTex: GpuTexture? = null,
        emissiveTex: GpuTexture? = null,
        hud: Boolean = false,
        isBom: Boolean = false,
        legacyMaterial: LegacyMaterial? = null,
        occlusionTex: GpuTexture? = null,
        specularTex: GpuTexture? = null,
        specularTextureOverride: Texture? = null,
        specularRequiresSrgbOverride: Boolean? = null,
        specularKhrOverride: TextureTransform? = null,
        specularChannelMask: Float? = null,
        extendedPbrTextures: ResolvedExtendedPbrTextures? = null,
        transmissionThicknessTextureOverride: Texture? = null,
        transmissionKhrOverride: TextureTransform? = null,
        thicknessKhrOverride: TextureTransform? = null,
        transmissionThicknessChannelMask: Float = TransmissionThicknessChannelMask.NONE,
        fallbackLuminanceBumpTex: GpuTexture? = null,
        priorityTier: Int = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
        distanceSq: Float = 0f,
        allowSecondaryMaps: Boolean = true,
        resolvedBase: ResolvedAvatarTexture? = null,
        canonicalUntinted: Boolean = false,
    ): Pair<MaterialInstance, String> = sceneSyncDelegate.instanceForWithLabel(o, f, tex, pbr, normalTex, mrTex, emissiveTex, hud, isBom, legacyMaterial, occlusionTex, specularTex, specularTextureOverride, specularRequiresSrgbOverride, specularKhrOverride, specularChannelMask, extendedPbrTextures, transmissionThicknessTextureOverride, transmissionKhrOverride, thicknessKhrOverride, transmissionThicknessChannelMask, fallbackLuminanceBumpTex, priorityTier, distanceSq, allowSecondaryMaps, resolvedBase, canonicalUntinted)
    internal fun resolveLegacyMaterial(o: SimObject, faceIndex: Int, app: FaceAppearance?): LegacyMaterial? = sceneSyncDelegate.resolveLegacyMaterial(o, faceIndex, app)

    /**
     * The resolved PBR values for one face (design §6, steps 3a–3b): the base material
     * asset for the face's id from the ObjectUpdate ExtraParams PARAMS_RENDER_MATERIAL
     * (0x80) block, resolved against the 0x4175 override from the scene store —
     * override → fetched base asset → sDefault, per the step-2 rule. A null UUID id
     * (or a face past the ids list) means no material: the resolve falls back to
     * sDefault under the override. Visible faces' assets are requested every frame;
     * MaterialFetcher.request is cheap once started. A face with neither id nor
     * override returns null and faceLit applies sDefault itself.
     */
    internal fun isMaterialResolved(id: UUID): Boolean = materialFetcher.peek(id) != null || materialFetcher.failure(id) != null

    internal fun isLegacyMaterialPending(id: UUID): Boolean = legacyMaterialFetcher?.isPending(id) == true

    internal fun resolvePbr(o: SimObject, f: GpuFace): ResolvedPbr? = resolvePbr(o, f.faceIndex)

    internal fun resolvePbr(o: SimObject, faceIndex: Int): ResolvedPbr? = sceneSyncDelegate.resolvePbr(o, faceIndex)
    internal fun resolvePbrNoFetch(o: SimObject, faceIndex: Int): ResolvedPbr? = sceneSyncDelegate.resolvePbrNoFetch(o, faceIndex)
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

    internal fun resolveBaseColorNoFetch(o: SimObject, faceIndex: Int): UUID? = sceneSyncDelegate.resolveBaseColorNoFetch(o, faceIndex)

    internal fun isPbrFaceVisibleNoFetch(o: SimObject, faceIndex: Int): Boolean = sceneSyncDelegate.isPbrFaceVisibleNoFetch(o, faceIndex)
    internal class CachedPreparedStaticCandidate(
        val faces: List<GpuFace>,
        val materialInstances: List<MaterialInstance>,
        val faceColors: FloatArray,
        val shaderPaths: Array<String>,
        val referencedTextures: Set<UUID>,
        val localHalfExtents: Vec3,
        val geomKind: String,
        val assetStr: String?,
        val batchKey: StaticInstanceBatchKey,
    )

    internal class PendingStaticInstance(
        val candidate: SceneDrawCandidate,
        val distMeters: Float,
        val sig: Int,
        val meshLod: String?,
        val castShadows: Boolean,
        val faces: List<GpuFace>,
        val materialInstances: List<MaterialInstance>,
        val faceColors: FloatArray,
        val shaderPaths: Array<String>,
        val referencedTextures: Set<UUID>,
        val hasPreviewMip: Boolean,
        val localHalfExtents: Vec3,
        val geomKind: String,
        val assetStr: String?,
        val batchKey: StaticInstanceBatchKey,
        val reusedFromCache: Boolean = false,
    )

    internal fun resolveStaticGeometryKey(o: SimObject, meshLod: String?): SharedGeometryKey? = resolveStaticGeometryKey(o, meshLod, session.heightmap)

    internal class FilamentBatchHandle(
        val entity: Int,
        val instanceBuffer: InstanceBuffer,
        val blendEntity: Int = 0,
        val blendInstanceBuffer: InstanceBuffer? = null,
        val shaderPaths: Array<String>,
        val boundMaterialInstances: List<MaterialInstance>,
        val ownedMaterialInstances: List<MaterialInstance>,
    )

    internal inner class StaticInstancePool {
        private val stickyPool = StickyStaticInstancePool<PendingStaticInstance, GpuFace, MaterialInstance, FilamentBatchHandle>()
        private val dirtyBatchCoordinator =
            StaticInstanceDirtyBatchCoordinator<StickyStaticInstanceBatch<GpuFace, MaterialInstance, FilamentBatchHandle>>()
        private val scratchUnionBox = Box()
        private val pendingDestroyInstanceBuffers = ArrayList<InstanceBuffer>()
        private val pendingDestroyMaterialInstances = ArrayList<MaterialInstance>()

        private fun updateScratchUnionBox(bounds: FloatArray): Box {
            scratchUnionBox.setCenter(bounds[0], bounds[1], bounds[2])
            scratchUnionBox.setHalfExtent(bounds[3], bounds[4], bounds[5])
            return scratchUnionBox
        }

        val totalInstanceCount: Int
            get() = stickyPool.totalInstanceCount

        var totalDrawCalls: Int = 0
            internal set

        var totalTriangleCount: Int = 0
            internal set

        val hasPreviewMips: Boolean
            get() = stickyPool.hasPreviewMips

        fun meshLodFor(localId: Long): String? = stickyPool.meshLodFor(localId)

        fun hasMember(localId: Long): Boolean = stickyPool.hasMember(localId)

        fun syncBatches(
            groups: List<Pair<StaticInstanceBatchKey, List<PendingStaticInstance>>>,
            maxBatchCreations: Int = Int.MAX_VALUE,
            deferredMemberIds: MutableSet<Long>? = null,
            onRetainDeferredMember: ((Long) -> Unit)? = null,
        ): StaticInstanceBatchSyncResult {
            sceneAddBatch.clear()
            sceneRemoveBatch.clear()
            var batchIntersectsProjector = false
            val checkProjectorFrustums = !projectorShadowSceneMotionDirty && activeProjectorFrustums.isNotEmpty()

            val result = stickyPool.syncBatches(
                groups = groups,
                maxBatchCreations = maxBatchCreations,
                deferredMemberIds = deferredMemberIds,
                onRetainDeferredMember = onRetainDeferredMember,
                localIdOf = { it.candidate.obj.localId },
                batchKeyOf = { it.batchKey },
                facesOf = { it.faces },
                materialsOf = { it.materialInstances },
                meshLodOf = { it.meshLod },
                referencedTexturesOf = { it.referencedTextures },
                hasPreviewMipOf = { it.hasPreviewMip },
                localHalfExtentsOf = { it.localHalfExtents },
                posXOf = { it.candidate.pos.x },
                posYOf = { it.candidate.pos.y },
                posZOf = { it.candidate.pos.z },
                rotXOf = { it.candidate.rot.x },
                rotYOf = { it.candidate.rot.y },
                rotZOf = { it.candidate.rot.z },
                rotWOf = { it.candidate.rot.w },
                scaleXOf = { abs(it.candidate.obj.scale.x) },
                scaleYOf = { abs(it.candidate.obj.scale.y) },
                scaleZOf = { abs(it.candidate.obj.scale.z) },
                faceColorsOf = { it.faceColors },
                onMemberTransformOrMembershipChanged = { prevX, prevY, prevZ, prevR, hasPrev, newX, newY, newZ, newR, hasNew ->
                    if (checkProjectorFrustums && !batchIntersectsProjector) {
                        if ((hasPrev && anyProjectorFrustumIntersects(prevX, prevY, prevZ, prevR)) ||
                            (hasNew && anyProjectorFrustumIntersects(newX, newY, newZ, newR))
                        ) {
                            batchIntersectsProjector = true
                        }
                    }
                },
                buildBatch = { key, template, memberIds, transforms, memberTransformInputs, memberBoundRadii, unionBounds, referencedTextures, hasPreviewMip, activeCount ->
                    buildBatch(
                        key = key,
                        faces = template.faces,
                        materialInstances = template.materialInstances,
                        shaderPaths = template.shaderPaths,
                        memberIds = memberIds,
                        transforms = transforms,
                        memberTransformInputs = memberTransformInputs,
                        memberBoundRadii = memberBoundRadii,
                        unionBox = updateScratchUnionBox(unionBounds),
                        meshLod = template.meshLod,
                        referencedTextures = referencedTextures,
                        hasPreviewMip = hasPreviewMip,
                        localHalfExtents = template.localHalfExtents,
                        activeCount = activeCount,
                    )
                },
                rebuildCompactedBatch = { oldBatch, memberIds, transforms, memberTransformInputs, memberBoundRadii, unionBounds, activeCount ->
                    buildBatch(
                        key = oldBatch.key,
                        faces = oldBatch.faces,
                        materialInstances = oldBatch.materialInstances,
                        shaderPaths = oldBatch.handle.shaderPaths,
                        memberIds = memberIds,
                        transforms = transforms,
                        memberTransformInputs = memberTransformInputs,
                        memberBoundRadii = memberBoundRadii,
                        unionBox = updateScratchUnionBox(unionBounds),
                        meshLod = oldBatch.meshLod,
                        referencedTextures = HashSet(oldBatch.referencedTextures),
                        hasPreviewMip = oldBatch.hasPreviewMip,
                        localHalfExtents = oldBatch.localHalfExtents,
                        activeCount = activeCount,
                    )
                },
                destroyBatch = { batch -> destroyBatch(batch) },
                onUploadTransforms = { existing ->
                    if (existing.transformsDirty) {
                        val count = existing.capacity
                        existing.handle.instanceBuffer.setLocalTransforms(existing.transforms, 0, count)
                        existing.handle.blendInstanceBuffer?.setLocalTransforms(existing.transforms, 0, count)
                        existing.transformsDirty = false
                        existing.boundsDirty = true
                        if (batchIntersectsProjector) {
                            projectorShadowSceneMotionDirty = true
                        }
                    }
                },
                onUploadColors = { existing ->
                    uploadBatchInstanceColors(existing)
                },
                onUpdateBounds = { existing, bounds ->
                    val transformsChanged = existing.transformsDirty
                    if (transformsChanged || existing.boundsDirty) {
                        val unionBox = updateScratchUnionBox(bounds)
                        WorldRenderOptimization.SplitRenderableLifecycle.forEachEntity(
                            existing.handle.entity,
                            existing.handle.blendEntity,
                        ) { ent ->
                            val ri = rm.getInstance(ent)
                            if (ri != 0) rm.setAxisAlignedBoundingBox(ri, unionBox)
                        }
                        existing.boundsDirty = false
                    }
                },
                onFlushSceneMutations = {
                    flushPendingSceneRemoves()
                    sceneAddBatch.flush { entities -> scene.addEntities(entities) }
                },
            )

            dirtyBatchCoordinator.clearDirtyBatches()
            var batchCalls = 0
            var batchTris = 0
            stickyPool.forEachBatch { batch ->
                val perInstanceTris = batch.faces.sumOf { it.indexCount / 3 }
                batchCalls += batch.faces.size
                batchTris += perInstanceTris * batch.activeCount
            }
            totalDrawCalls = batchCalls
            totalTriangleCount = batchTris
            return result
        }

        fun updateMemberTransform(localId: Long, o: SimObject, pos: Vec3, rot: Quat): Boolean {
            val batch = stickyPool.memberToBatch[localId] ?: return false
            val idx = stickyPool.memberToIndex[localId] ?: return false
            val sx = abs(o.scale.x)
            val sy = abs(o.scale.y)
            val sz = abs(o.scale.z)
            if (StaticInstancingPolicy.memberTransformInputMatches(
                    stored = batch.memberTransformInputs,
                    index = idx,
                    px = pos.x,
                    py = pos.y,
                    pz = pos.z,
                    rx = rot.x,
                    ry = rot.y,
                    rz = rot.z,
                    rw = rot.w,
                    sx = sx,
                    sy = sy,
                    sz = sz,
                )
            ) {
                return false
            }
            StaticInstancingPolicy.writeTransformInputs(
                out = batch.memberTransformInputs,
                index = idx,
                px = pos.x,
                py = pos.y,
                pz = pos.z,
                rx = rot.x,
                ry = rot.y,
                rz = rot.z,
                rw = rot.w,
                sx = sx,
                sy = sy,
                sz = sz,
            )
            val base = idx * 16
            val prevX = batch.transforms[base + 12]
            val prevY = batch.transforms[base + 13]
            val prevZ = batch.transforms[base + 14]
            val prevR = batch.memberBoundRadii[idx]
            if (!dirtyBatchCoordinator.stageMemberTransform(
                    batch = batch,
                    memberIndex = idx,
                    posX = pos.x,
                    posY = pos.y,
                    posZ = pos.z,
                    rotX = rot.x,
                    rotY = rot.y,
                    rotZ = rot.z,
                    rotW = rot.w,
                    scaleX = sx,
                    scaleY = sy,
                    scaleZ = sz,
                )
            ) {
                return false
            }
            val newR = batch.memberBoundRadii[idx]
            if (activeProjectorFrustums.isNotEmpty() &&
                (
                    anyProjectorFrustumIntersects(prevX, prevY, prevZ, prevR) ||
                        anyProjectorFrustumIntersects(pos.x, pos.y, pos.z, newR)
                    )
            ) {
                projectorShadowSceneMotionDirty = true
            }
            return true
        }

        fun flushDirtyBatches() {
            val _ = dirtyBatchCoordinator.flushDirtyBatches(
                onUploadTransforms = { batch ->
                    batch.handle.instanceBuffer.setLocalTransforms(batch.transforms, 0, batch.capacity)
                    batch.handle.blendInstanceBuffer?.setLocalTransforms(batch.transforms, 0, batch.capacity)
                },
                onUpdateBounds = { batch, bounds ->
                    val unionBox = updateScratchUnionBox(bounds)
                    WorldRenderOptimization.SplitRenderableLifecycle.forEachEntity(batch.handle.entity, batch.handle.blendEntity) { ent ->
                        val ri = rm.getInstance(ent)
                        if (ri != 0) rm.setAxisAlignedBoundingBox(ri, unionBox)
                    }
                },
            )
        }

        fun hasTexture(textureId: UUID): Boolean {
            var found = false
            stickyPool.forEachBatch { batch ->
                if (!found && textureId in batch.referencedTextures) found = true
            }
            return found
        }

        fun hasAnyTexture(uploaded: Set<UUID>): Boolean {
            if (uploaded.isEmpty()) return false
            var found = false
            stickyPool.forEachBatch { batch ->
                if (!found && StaticInstancingPolicy.hasAnyReferencedTexture(batch.referencedTextures, uploaded)) {
                    found = true
                }
            }
            return found
        }

        fun collectActiveFaces(out: MutableSet<GpuFace>) {
            stickyPool.forEachBatch { batch ->
                val _ = out.addAll(batch.faces)
            }
        }

        fun collectActiveTextures(out: MutableSet<UUID>) {
            stickyPool.forEachBatch { batch ->
                val _ = out.addAll(batch.referencedTextures)
            }
        }

        fun collectActiveMaterialInstances(out: MutableSet<Long>, renderableManager: RenderableManager) {
            stickyPool.forEachBatch { batch ->
                val templates = batch.materialInstances
                for (i in templates.indices) {
                    val handle = safeMaterialNativeObject(templates[i])
                    if (handle != 0L) {
                        val _ = out.add(handle)
                    }
                }
                WorldRenderOptimization.SplitRenderableLifecycle.forEachEntity(batch.handle.entity, batch.handle.blendEntity) { ent ->
                    val ri = renderableManager.getInstance(ent)
                    if (ri == 0) return@forEachEntity
                    val primCount = renderableManager.getPrimitiveCount(ri)
                    for (i in 0 until primCount) {
                        val handle = safeMaterialNativeObject(renderableManager.getMaterialInstanceAt(ri, i))
                        if (handle != 0L) {
                            val _ = out.add(handle)
                        }
                    }
                }
            }
        }

        fun collectScopedProjectorMaterialHandles(
            projectors: List<SpotProjector>,
            out: MutableSet<Long>,
        ) {
            stickyPool.forEachBatch { batch ->
                val count = batch.memberIds.size
                var intersects = false
                for (i in 0 until count) {
                    if (batch.memberIds[i] == StaticInstancingPolicy.VACANT_SLOT_MEMBER_ID) continue
                    val base = i * 16
                    if (intersectsAnyProjectorInfluenceSphere(
                            projectors = projectors,
                            cx = batch.transforms[base + 12],
                            cy = batch.transforms[base + 13],
                            cz = batch.transforms[base + 14],
                            radius = batch.memberBoundRadii[i],
                        )
                    ) {
                        intersects = true
                        break
                    }
                }
                if (intersects) {
                    val mats = batch.handle.boundMaterialInstances
                    for (i in mats.indices) {
                        val handle = safeMaterialNativeObject(mats[i])
                        if (handle != 0L) {
                            val _ = out.add(handle)
                        }
                    }
                }
            }
        }

        fun destroyAll() {
            dirtyBatchCoordinator.clearDirtyBatches()
            sceneRemoveBatch.clear()
            stickyPool.clearAll { batch ->
                destroyBatch(batch)
            }
            flushPendingSceneRemoves()
            totalDrawCalls = 0
            totalTriangleCount = 0
            preparedStaticCandidateCache.clear()
        }

        private fun buildBatch(
            key: StaticInstanceBatchKey,
            faces: List<GpuFace>,
            materialInstances: List<MaterialInstance>,
            shaderPaths: Array<String>,
            memberIds: LongArray,
            transforms: FloatArray,
            memberTransformInputs: FloatArray,
            memberBoundRadii: FloatArray,
            unionBox: Box,
            meshLod: String?,
            referencedTextures: MutableSet<UUID>,
            hasPreviewMip: Boolean,
            localHalfExtents: Vec3,
            activeCount: Int,
        ): StickyStaticInstanceBatch<GpuFace, MaterialInstance, FilamentBatchHandle> {
            val count = memberIds.size
            val splitPlan = WorldRenderOptimization.resolveSplitRenderablePlan(
                shaderPaths = shaderPaths,
                isMirror = false,
                hud = false,
            )
            val boundMaterialInstances = ArrayList<MaterialInstance>(faces.size)
            val ownedMaterialInstances = ArrayList<MaterialInstance>()
            for (faceIdx in faces.indices) {
                val templateMi = materialInstances[faceIdx]
                val shaderPath = shaderPaths[faceIdx]
                val boundMi = if (StaticInstancingPolicy.supportsPerInstanceTint(shaderPath) &&
                    safeMaterialNativeObject(templateMi) != 0L &&
                    templateMi.material.hasParameter("uInstanceColors")
                ) {
                    materials.duplicateStaticBatchInstance(
                        template = templateMi,
                        isLit = shaderPath.startsWith("prim_lit"),
                    ).also { dup ->
                        val _ = ownedMaterialInstances.add(dup)
                    }
                } else {
                    templateMi
                }
                val _ = boundMaterialInstances.add(boundMi)
            }
            val instanceBuffer = InstanceBuffer.Builder(count)
                .localTransforms(transforms)
                .build(engine)
            val entity = EntityManager.get().create()
            tm.create(entity)
            val wireframe = renderDebugFilter.showWireframe
            val b = RenderableManager.Builder(splitPlan.primaryFaceIndices.size)
            for ((primIdx, faceIdx) in splitPlan.primaryFaceIndices.withIndex()) {
                val f = faces[faceIdx]
                bindFaceGeometry(b, primIdx, f, wireframe)
                b.material(primIdx, boundMaterialInstances[faceIdx])
            }
            b.instances(count, instanceBuffer)
                .boundingBox(unionBox)
                .priority(splitPlan.primaryPriority)
                .culling(true)
                .castShadows(key.castShadows)
                .receiveShadows(shadowsSupported)
            splitPlan.primaryWaterLayerMaskValues?.let { layerValues ->
                b.layerMask(WaterRenderLayers.NON_CASTER_LAYER_SELECT, layerValues)
            }
            b.build(engine, entity)
            sceneAddBatch.add(entity)

            var blendEntity = 0
            var blendInstanceBuffer: InstanceBuffer? = null
            if (splitPlan.isMixed) {
                val bBuf = InstanceBuffer.Builder(count)
                    .localTransforms(transforms)
                    .build(engine)
                val bEnt = EntityManager.get().create()
                tm.create(bEnt)
                val bb = RenderableManager.Builder(splitPlan.blendFaceIndices.size)
                for ((primIdx, faceIdx) in splitPlan.blendFaceIndices.withIndex()) {
                    val f = faces[faceIdx]
                    bindFaceGeometry(bb, primIdx, f, wireframe)
                    bb.material(primIdx, boundMaterialInstances[faceIdx])
                }
                bb.instances(count, bBuf)
                    .boundingBox(unionBox)
                    .priority(splitPlan.blendPriority ?: FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES)
                    .culling(true)
                    .castShadows(false)
                    .receiveShadows(shadowsSupported)
                splitPlan.blendWaterLayerMaskValues?.let { layerValues ->
                    bb.layerMask(WaterRenderLayers.NON_CASTER_LAYER_SELECT, layerValues)
                }
                bb.build(engine, bEnt)
                sceneAddBatch.add(bEnt)
                blendEntity = bEnt
                blendInstanceBuffer = bBuf
            }
            return StickyStaticInstanceBatch(
                key = key,
                handle = FilamentBatchHandle(
                    entity = entity,
                    instanceBuffer = instanceBuffer,
                    blendEntity = blendEntity,
                    blendInstanceBuffer = blendInstanceBuffer,
                    shaderPaths = shaderPaths,
                    boundMaterialInstances = boundMaterialInstances,
                    ownedMaterialInstances = ownedMaterialInstances,
                ),
                faces = faces,
                materialInstances = materialInstances,
                memberIds = memberIds,
                transforms = transforms,
                memberTransformInputs = memberTransformInputs,
                memberBoundRadii = memberBoundRadii,
                meshLod = meshLod,
                referencedTextures = referencedTextures,
                hasPreviewMip = hasPreviewMip,
                localHalfExtents = localHalfExtents,
                activeCount = activeCount,
            )
        }

        private fun uploadBatchInstanceColors(
            batch: StickyStaticInstanceBatch<GpuFace, MaterialInstance, FilamentBatchHandle>,
        ) {
            val count = batch.capacity
            val boundMats = batch.handle.boundMaterialInstances
            val shaderPaths = batch.handle.shaderPaths
            for (faceIdx in boundMats.indices) {
                if (!StaticInstancingPolicy.supportsPerInstanceTint(shaderPaths[faceIdx])) continue
                val mi = boundMats[faceIdx]
                if (safeMaterialNativeObject(mi) == 0L) continue
                if (!mi.material.hasParameter("uInstanceColors")) continue
                mi.setParameter(
                    "uInstanceColors",
                    MaterialInstance.FloatElement.FLOAT4,
                    batch.instanceColors,
                    faceIdx * count * 4,
                    count,
                )
            }
        }

        private fun destroyBatch(batch: StickyStaticInstanceBatch<GpuFace, MaterialInstance, FilamentBatchHandle>) {
            for (id in batch.referencedTextures) {
                gpuTextures.touch(id)
            }
            WorldRenderOptimization.SplitRenderableLifecycle.forEachEntity(batch.handle.entity, batch.handle.blendEntity) { ent ->
                sceneAddBatch.removeIfPresent(ent)
                sceneRemoveBatch.add(ent)
            }
            batch.handle.blendInstanceBuffer?.let { val _ = pendingDestroyInstanceBuffers.add(it) }
            val _ = pendingDestroyInstanceBuffers.add(batch.handle.instanceBuffer)
            val ownedMats = batch.handle.ownedMaterialInstances
            for (i in ownedMats.indices) {
                val mi = ownedMats[i]
                materials.unregisterStaticBatchInstance(mi)
                val _ = pendingDestroyMaterialInstances.add(mi)
            }
        }

        private fun flushPendingSceneRemoves() {
            sceneRemoveBatch.flushRemoveAndDestroy(
                removeBatch = { entities -> scene.removeEntities(entities) },
                destroyEntity = { ent ->
                    engine.destroyEntity(ent)
                    EntityManager.get().destroy(ent)
                },
            )
            for (i in pendingDestroyInstanceBuffers.indices) {
                engine.destroyInstanceBuffer(pendingDestroyInstanceBuffers[i])
            }
            pendingDestroyInstanceBuffers.clear()
            for (i in pendingDestroyMaterialInstances.indices) {
                val mi = pendingDestroyMaterialInstances[i]
                if (safeMaterialNativeObject(mi) != 0L) {
                    engine.destroyMaterialInstance(mi)
                }
            }
            pendingDestroyMaterialInstances.clear()
        }
    }

    internal fun buildDrawn(
        o: SimObject,
        sig: Int,
        faces: List<GpuFace>,
        target: Scene = scene,
        hud: Boolean = false,
        ownsFaces: Boolean = false,
        ownedFaces: BooleanArray? = null,
        isRiggedAttachment: Boolean = false,
        isAnimesh: Boolean = false,
        animeshRootLocalId: Long? = null,
        ownerAvatarLocalId: Long? = null,
        riggedSkin: LlMesh.MeshSkin? = null,
        jointBounds: MeshSkinner.JointBounds? = null,
        initialPosedBounds: FloatArray? = null,
        cpuSkinningFaces: List<MeshFace>? = null,
        baseFlexMesh: List<MeshFace>? = null,
        isGpuSkinned: Boolean = false,
        boneCount: Int = 0,
        activeJointIndices: IntArray? = null,
        castShadows: Boolean = !hud,
        isSelfAvatar: Boolean = false,
        isBodyAttachment: Boolean = false,
        isSelfAttachment: Boolean = false,
        attachmentPointName: String? = null,
        meshAssetId: String? = null,
        meshLod: String? = null,
        geometryKind: String = "Prim",
        pendingSceneAdditions: EntityBatchBuffer? = null,
        morphTargetBuffer: MorphTargetBuffer? = null,
    ): Drawn? = sceneSyncDelegate.buildDrawn(o, sig, faces, target, hud, ownsFaces, ownedFaces, isRiggedAttachment, isAnimesh, animeshRootLocalId, ownerAvatarLocalId, riggedSkin, jointBounds, initialPosedBounds, cpuSkinningFaces, baseFlexMesh, isGpuSkinned, boneCount, activeJointIndices, castShadows, isSelfAvatar, isBodyAttachment, isSelfAttachment, attachmentPointName, meshAssetId, meshLod, geometryKind, pendingSceneAdditions, morphTargetBuffer)

    internal fun totalTrackedGeometryBytes(): Long = primCache.totalEstimatedBytes +
        foliageCache.totalEstimatedBytes +
        meshCache.totalEstimatedBytes +
        riggedMeshCache.totalEstimatedBytes +
        sculptCache.totalEstimatedBytes +
        ownedDrawnGeometryTracker.totalBytes
    internal fun refreshTextures(d: Drawn, o: SimObject, hud: Boolean = false, distMeters: Float = 0f) = materialTextureDelegate.refreshTextures(d, o, hud, distMeters)
    internal fun fetchResolvedBaseFaceTexture(
        effectiveId: UUID,
        isBaseMedia: Boolean,
        colorSpace: TextureColorSpace,
        prioritize: Boolean,
        prioTier: Int,
        distMeters: Float,
        targetDim: Int,
    ): GpuTexture? = materialTextureDelegate.fetchResolvedBaseFaceTexture(effectiveId, isBaseMedia, colorSpace, prioritize, prioTier, distMeters, targetDim)
    internal fun fetchLinearSecondaryTexture(
        id: UUID?,
        prioritize: Boolean,
        prioTier: Int,
        distMeters: Float,
        targetDim: Int,
        usage: TextureUsage = defaultTextureUsage(TextureColorSpace.LINEAR),
    ): GpuTexture? = materialTextureDelegate.fetchLinearSecondaryTexture(id, prioritize, prioTier, distMeters, targetDim, usage)
    internal fun fetchEmissiveSecondaryTexture(
        emissiveId: UUID?,
        mediaId: UUID?,
        prioritize: Boolean,
        prioTier: Int,
        distMeters: Float,
        targetDim: Int,
    ): GpuTexture? = materialTextureDelegate.fetchEmissiveSecondaryTexture(emissiveId, mediaId, prioritize, prioTier, distMeters, targetDim)
    internal fun fetchSpecularSecondaryTexture(
        id: UUID?,
        prioritize: Boolean,
        prioTier: Int,
        distMeters: Float,
        targetDim: Int,
    ): GpuTexture? = materialTextureDelegate.fetchSpecularSecondaryTexture(id, prioritize, prioTier, distMeters, targetDim)
    internal fun syncAvatarSilhouetteOverlayTransformAndBones(avatarLocalId: Long, d: Drawn) = materialTextureDelegate.syncAvatarSilhouetteOverlayTransformAndBones(avatarLocalId, d)
    internal fun destroyAvatarSilhouetteOverlay(avatarLocalId: Long) = materialTextureDelegate.destroyAvatarSilhouetteOverlay(avatarLocalId)
    internal fun destroyLoadingAvatarSilhouetteMaterial(avatarLocalId: Long) = materialTextureDelegate.destroyLoadingAvatarSilhouetteMaterial(avatarLocalId)
    internal fun touchDrawnTextures(d: Drawn) = materialTextureDelegate.touchDrawnTextures(d)
    internal fun destroyDrawn(d: Drawn) = materialTextureDelegate.destroyDrawn(d)
    internal fun finishDestroyDrawn(d: Drawn) = materialTextureDelegate.finishDestroyDrawn(d)
    // ---- environment (sky, water, light) ------------------------------------------------------

    internal var lastEnv = 0L
    internal var lastSyncedDynamicSkyIbl: Boolean? = null

    internal fun bindWaterRefractionMap(texture: Texture?, depthTexture: Texture? = null) = environmentDelegate.bindWaterRefractionMap(texture, depthTexture)
    internal fun resolveEffectiveParticleDepthTexture(candidate: Texture?): Texture? = environmentDelegate.resolveEffectiveParticleDepthTexture(candidate)
    internal fun applyParticleDepthBinding(
        slot: FilamentParticleBatchSlot,
        depthTexture: Texture?,
        force: Boolean = false,
    ) = environmentDelegate.applyParticleDepthBinding(slot, depthTexture, force)
    internal fun bindParticleSceneDepthMap(depthTexture: Texture?) = environmentDelegate.bindParticleSceneDepthMap(depthTexture)
    internal fun unbindPlanarMirrorForNonMonoPass() = environmentDelegate.unbindPlanarMirrorForNonMonoPass()
    internal fun unbindWaterPlanarReflectionForNonMonoPass() = environmentDelegate.unbindWaterPlanarReflectionForNonMonoPass()
    internal fun applyReadyReflections() {
        applyReadyReflections(renderer = null)
    }

    internal fun applyReadyReflections(renderer: Renderer?) = environmentDelegate.applyReadyReflections(renderer)
    internal fun syncEnvironment(now: Long) = environmentDelegate.syncEnvironment(now)
    internal fun syncSunShadows() = environmentDelegate.syncSunShadows()
    internal fun isArCoreAllowedOnRenderThread(): Boolean = environmentDelegate.isArCoreAllowedOnRenderThread()
    internal val shouldUseArCoreBackdrop: Boolean
        get() = arCorePassthroughRequested &&
            arCorePassthroughSupported &&
            !stereoPreviewEnabled &&
            cubemapPoseOverride == null &&
            isArCoreAllowedOnRenderThread()

    internal fun desiredWindowSwapChainFlags(): Long = environmentDelegate.desiredWindowSwapChainFlags()
    internal fun syncStudioBackdrop(mode: StudioBackdropMode) = environmentDelegate.syncStudioBackdrop(mode)
    internal fun syncArCorePassthroughFrame(
        dt: Float,
        avatarFootPos: Vec3,
    ) = environmentDelegate.syncArCorePassthroughFrame(dt, avatarFootPos)
    internal fun teardownArCorePassthroughResources() = environmentDelegate.teardownArCorePassthroughResources()
    internal fun syncStudioLight(state: StudioLightState, pose: CameraPose) = environmentDelegate.syncStudioLight(state, pose)
    internal fun syncCameraExposure() = environmentDelegate.syncCameraExposure()
    internal fun syncGlow() = environmentDelegate.syncGlow()
    internal fun syncQualityPostOptions() = environmentDelegate.syncQualityPostOptions()
    internal fun syncAuroraFog(aurora: AuroraAtmosphereFrame) = environmentDelegate.syncAuroraFog(aurora)
    // ---- particles -----------------------------------------------------------------------------

    internal fun stepParticles(dt: Float) = particleDelegate.stepParticles(dt)
    internal fun destroyParticleBatches(touchTextures: Boolean = true) = particleDelegate.destroyParticleBatches(touchTextures)
    internal fun rebindParticleBatchTexture(
        oldTexture: Texture,
        replacement: Texture?,
        replacementRequiresShaderSrgbDecode: Boolean = false,
    ) = particleDelegate.rebindParticleBatchTexture(oldTexture, replacement, replacementRequiresShaderSrgbDecode)
    internal fun invalidateEvictedTexture(textureId: UUID) = particleDelegate.invalidateEvictedTexture(textureId)
    // ---- input ---------------------------------------------------------------------------------

    internal fun createTouchController(): ViewportTouchController {
        val viewConfig = ViewConfiguration.get(context)
        val touchSlop = viewConfig.scaledTouchSlop.toFloat().coerceAtLeast(16f)
        val doubleTapSlop = viewConfig.scaledDoubleTapSlop.toFloat().coerceAtLeast(touchSlop * 2f)
        return ViewportTouchController(
            cameraRig = cameraRig,
            touchSlopPx = touchSlop,
            tapMaxDurationMs = TAP_MAX_MS,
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
            onGizmoPressureUpdate = gizmoController::updatePointerPressure,
            canHandoffGizmoToTwoFingerCamera = { gizmoController.isTerrainSculptActive },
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
            isCameraPassthroughActive = {
                cinematicLook.studioBackdrop.isTransparentPassthrough && postProcessingSupported
            },
            onPassthroughDrag = { panDx, panDy, viewHeight ->
                val yawDeltaRad = -panDx * 0.006f
                if (arCoreSessionActive) {
                    arCoreEglBridge?.adjustAnchorYaw(yawDeltaRad)
                } else {
                    val verticalScale = (cameraRig.distance * 0.55f / viewHeight.coerceAtLeast(1)).coerceIn(0.0008f, 0.01f)
                    val verticalDeltaMeters = panDy * verticalScale
                    cameraRig.adjustPassthroughFraming(
                        deltaYawRad = yawDeltaRad,
                        deltaVerticalMeters = verticalDeltaMeters,
                    )
                }
            },
            onPassthroughPinch = { pinchRatio ->
                if (arCoreSessionActive) {
                    arCoreEglBridge?.scaleAnchor(pinchRatio)
                } else {
                    cameraRig.scalePassthroughSubject(pinchRatio)
                }
            },
            onPassthroughRecenterTap = {
                cameraRig.recenterPassthroughFraming()
                onCameraPassthroughRecenter?.invoke()
            },
            onPassthroughTap = { x, y ->
                if (arCoreSessionActive) {
                    pendingArCoreTapX = x
                    pendingArCoreTapY = y
                } else {
                    cameraRig.recenterPassthroughFraming()
                    onCameraPassthroughRecenter?.invoke()
                }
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

    // ---- 3D render diagnostics & tap-to-inspect ------------------------------------------------

    override fun trimMemory(aggressive: Boolean) {
        trimMemory(if (aggressive) MemoryTrimTier.AGGRESSIVE else MemoryTrimTier.NORMAL)
    }

    override fun trimMemory(tier: MemoryTrimTier) {
        trimDispatcher.requestTrim(tier)
    }

    fun memoryResidencySnapshot(): app.linkpoint.viewer.RendererMemoryResidency = diagnosticsDelegate.memoryResidencySnapshot()
    override fun updateDeviceTier(tier: DeviceTier) = diagnosticsDelegate.updateDeviceTier(tier)
    override fun invalidateGpuCaches(
        flushTextures: Boolean,
        flushGeometry: Boolean,
        flushMedia: Boolean,
    ) = diagnosticsDelegate.invalidateGpuCaches(flushTextures, flushGeometry, flushMedia)
    internal fun detachLocalProbeFromIbl() = diagnosticsDelegate.detachLocalProbeFromIbl()
    internal fun drainPendingTrim(fromStoppedHandler: Boolean = false) = diagnosticsDelegate.drainPendingTrim(fromStoppedHandler)
    internal fun drainPendingDeviceTier() = diagnosticsDelegate.drainPendingDeviceTier()
    internal fun drainPendingBudget() = diagnosticsDelegate.drainPendingBudget()

    override fun evictTextures(ids: Collection<UUID>) = diagnosticsDelegate.evictTextures(ids)
    override fun evictLocalTextures() = diagnosticsDelegate.evictLocalTextures()
    override fun evictMeshes(ids: Collection<UUID>) = diagnosticsDelegate.evictMeshes(ids)
    override fun evictLocalMeshes() = diagnosticsDelegate.evictLocalMeshes()
    internal fun drainPendingGpuCacheFlush() = diagnosticsDelegate.drainPendingGpuCacheFlush()
    internal fun evictInactiveCachesOnRegionChange() = diagnosticsDelegate.evictInactiveCachesOnRegionChange()
    internal fun collectActiveTextureIds(): Set<UUID> = diagnosticsDelegate.collectActiveTextureIds()
    internal fun reclaimRetiredGeometry() = diagnosticsDelegate.reclaimRetiredGeometry()
    internal fun reclaimUnusedRetiredMaterials() = diagnosticsDelegate.reclaimUnusedRetiredMaterials()
    internal fun peekDiagnosticTextureInfo(id: UUID): DiagnosticTextureInfo? = gpuTextures.peekAnyResident(id)?.let { DiagnosticTextureInfo(it.isPreviewMip, it.isFullyTransparent) }

    internal fun baseColorSpaceForFace(
        hud: Boolean,
        fullbright: Boolean,
        glow: Float,
        allowLitBlend: Boolean,
        faceAlpha: Float,
        isBom: Boolean,
        textureHasAlpha: Boolean,
        textureFullyTransparent: Boolean,
        pbr: ResolvedPbr?,
        legacyMat: LegacyMaterial?,
    ): TextureColorSpace = diagnosticsDelegate.baseColorSpaceForFace(hud, fullbright, glow, allowLitBlend, faceAlpha, isBom, textureHasAlpha, textureFullyTransparent, pbr, legacyMat)
    internal fun buildDiagnosticRayTargetsOnMainThread(pose: CameraPose, fov: Float): List<SharedPendingRayTarget> = diagnosticsDelegate.buildDiagnosticRayTargetsOnMainThread(pose, fov)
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
    // ---- teardown ------------------------------------------------------------------------------

    override fun destroy() {
        if (destroyed) return
        destroyed = true
        cubemapCapture.onLifecycleStoppedOrDestroyed()
        clearFirstFrameCallback()
        firstFrameGate.markDestroyed()
        trimDispatcher.cancel()
        cancelPendingMaterialWarmups()
        val recorder = videoRecorder
        videoRecorder = null
        attachedSurface?.holder?.removeCallback(this)
        attachedSurface = null
        detachExternalDisplay()
        viewportPicker.shutdown()
        bgPrepWorker.shutdown()
        geometryWorker.shutdown()
        clearReadyFlexGeometry()
        cachedHeightmapSnapshot = null
        cachedHeightmapSnapshotVersion = -1
        pickingSupport.clearSculptFaceCache()
        stop()
        frameMetricsBridge.destroy()
        pssSampler.destroy()
        performanceHintController.close()
        val _ = destroyFilamentRendererBounded(
            timeoutNanos = DESTROY_FLUSH_TIMEOUT_NS,
            flushAndWait = { ns -> engine.flushAndWait(ns) },
            hasAnySwapChain = { swapChainCoordinator.hasAnySwapChain },
            onInitialFlushTimeout = { waitedNanos ->
                android.util.Log.w(
                    "WorldRenderer",
                    "Filament engine.flushAndWait($waitedNanos ns) timed out during renderer destroy",
                )
            },
            onPostSwapChainFlushTimeout = { waitedNanos ->
                android.util.Log.w(
                    "WorldRenderer",
                    "Filament engine.flushAndWait($waitedNanos ns) timed out during renderer swapchain destroy",
                )
            },
            destroySceneResources = {
                if (recorder?.destroy() == false) {
                    return@destroyFilamentRendererBounded false
                }
                for (d in drawn.values) destroyDrawn(d)
                drawn.clear()
                ownedDrawnGeometryTracker.clear()
                preparedStaticCandidateCache.clear()
                staticInstancePool.destroyAll()
                readyAttachmentsVersion++
                animatedDrawnIds.clear()
                flexDrawnIds.clear()
                texAnimDrawnIds.clear()
                cpuSkinRequiredIds.clear()
                hasPendingStreams = false
                lastMaterialCompletionVersion = -1L
                lastLegacyMaterialCompletionVersion = -1L
                if (beaconEntity != 0) {
                    if (beaconAddedToScene) scene.remove(beaconEntity)
                    engine.destroyEntity(beaconEntity)
                    EntityManager.get().destroy(beaconEntity)
                    beaconEntity = 0
                }
                destroyCategoryBeaconResources()
                physicsOverlayRenderer.destroy(engine, scene)
                beaconFace?.destroy(engine)
                beaconFace = null
                if (beaconUsesCustomFilamat) {
                    beaconMaterial?.let { engine.destroyMaterialInstance(it) }
                }
                beaconMaterial = null
                beaconUsesCustomFilamat = false
                clearParcelOverlayRenderables()
                for (avId in avatarSilhouetteOverlays.keys.toList()) destroyAvatarSilhouetteOverlay(avId)
                for (avId in loadingAvatarSilhouetteMaterials.keys.toList()) destroyLoadingAvatarSilhouetteMaterial(avId)
                avatarRevealCoordinator.clear()
                pendingRiggedAttachmentOwners.clear()
                avatarRenderer.clear()
                ownerTransformCache.clear()
                hudRenderer.destroy()
                for (localId in lightEntities.keys.toList()) destroyLightEntity(localId)
                lightFader.reset()
                lightSyncGate.invalidate()
                clearLightSyncScratch()
                primCache.destroyAll { it.destroy(engine) }
                foliageCache.destroyAll { it.destroy(engine) }
                meshCache.destroyAll { it.destroy(engine) }
                riggedMeshCache.destroyAll { it.destroy(engine) }
                sharedAvatarMorphTargetBufferCache.destroyAll { engine.destroyMorphTargetBuffer(it) }
                riggedCompactedActiveJoints.clear()
                riggedCompactedJointBounds.clear()
                sculptCache.destroyAll { it.destroy(engine) }
                destroyParticleBatches(touchTextures = false)
                particleStepCoordinator.clear()
                particleStepBatches.clear()
                predictivePreloadCoordinator.clearWarmQueue()
                if (sharedPool.textureStreamer.onTexturePooled === sharedTexturePooledListener) {
                    sharedPool.textureStreamer.onTexturePooled = null
                }
                gpuTextures.onBeforeDestroyTexture = null
                // Destroy all renderers and MaterialInstances BEFORE gpuTextures.destroy() so Filament
                // never observes a live MaterialInstance referencing a destroyed Texture.
                bindWaterRefractionMap(null)
                bindParticleSceneDepthMap(null)
                terrain.destroy()
                environmentRenderer.destroy()
                weatherRenderer.destroy()
                scene.skybox = null
                studioSkybox?.let { engine.destroySkybox(it) }
                studioSkybox = null
                view.colorGrading = null
                appliedColorGrading?.let { engine.destroyColorGrading(it) }
                appliedColorGrading = null
                appliedColorGradingKey = null
                lastColorGradingInputChangeNanos = null
                lookCompareDelegate.destroy(engine)
                engine.destroyColorGrading(neutralFallbackColorGrading)
                waterPrimRenderer.destroy()
                waterPrimSyncCache.clear()
                refractionPass.destroy()
                sceneDepthPass.destroy()
                refractionPassLeft?.destroy()
                refractionPassLeft = null
                refractionPassRight?.destroy()
                refractionPassRight = null
                ibl.destroy(engine, scene)
                activeLocalProbeTexture = null
                activeLocalProbeSh = null
                materials.unbindLocalBoxProbeToWhiteCubemap()
                localProbeCapturePass.destroy()
                reflections.destroy(engine, scene) // destroys the skybox (flat or cubemap), then its texture
                cubemapGgxPrefilterPass.destroy()
                val arLayerFlushed = arCoreSceneLayer?.destroy() ?: true
                arCoreSceneLayer = null
                arCoreEglBridge?.release()
                arCoreEglBridge = null
                arCoreSessionActive = false
                arCoreConsecutiveTransferErrors = 0
                arCoreCustomProjection = null
                arCoreLightingOverrideActive = false
                if (!arLayerFlushed) {
                    return@destroyFilamentRendererBounded false
                }
                studioLightEntity?.let { entity ->
                    scene.remove(entity)
                    lm.destroy(entity)
                    engine.destroyEntity(entity)
                    EntityManager.get().destroy(entity)
                }
                studioLightEntity = null
                _studioLightThermalCapActive.value = false
                scene.remove(sunEntity)
                engine.destroyEntity(sunEntity)
                EntityManager.get().destroy(sunEntity)
                materials.destroy()
                if (legacyBumpCacheLazy.isInitialized()) {
                    legacyBumpCache.destroy()
                }
                if (splitSpecularGpuCacheLazy.isInitialized()) {
                    splitSpecularGpuCache.onBeforeDestroyTexture = null
                    splitSpecularGpuCache.destroy()
                }
                if (splitTransmissionThicknessGpuCacheLazy.isInitialized()) {
                    splitTransmissionThicknessGpuCache.onBeforeDestroyTexture = null
                    splitTransmissionThicknessGpuCache.destroy()
                }
                planarMirrorPass.destroy()
                waterPlanarReflectionPass.destroy()
                projectorShadowPass.destroy()
                projectorGoboAtlasPass.destroy()
                gpuTextures.destroy()
                pendingHdrCapture.getAndSet(null)?.let { req ->
                    req.cancelled.set(true)
                    req.finish(null)
                }
                inFlightHdrResources.drainAndReleaseAll { res ->
                    res.release(engine, textureDestroyer)
                }
                true
            },
            abandonResourcesCpuOnly = {
                val _ = recorder?.destroy(abandonSwapChain = true)
                abandonStalledEngineOnDestroy()
            },
            flushAllTextures = { textureDestroyer.flushAll() },
            destroyAllSwapChains = { swapChainCoordinator.destroyAll() },
            abandonAllSwapChains = { swapChainCoordinator.abandonAll() },
            releaseScratchBuffers = { Geometry.releaseScratchBuffers() },
            destroyEngineAndCoreHandles = {
                view.scene = null
                view.camera = null
                view.renderTarget = null
                engine.destroyView(view)
                engine.destroyScene(scene)
                engine.destroyRenderer(renderer)
                engine.destroyCameraComponent(cameraEntity)
                EntityManager.get().destroy(cameraEntity)
                engine.destroy()
            },
            onAbandonStalledBackend = { stage ->
                teardownAbandoned = true
                inFlightHdrResources.abandonAll()
                android.util.Log.e(
                    "WorldRenderer",
                    "Abandoning synchronous Filament SwapChain/Engine teardown at $stage after flushAndWait timeout to avoid permanent main-thread wedge",
                )
            },
        )
    }

    /**
     * Emergency CPU-only teardown used when `engine.flushAndWait` timed out at the start of
     * [destroy] because Filament's backend thread is wedged: clears Kotlin caches/listeners and
     * stops worker threads without enqueuing native `Engine.destroy*` calls onto a stalled
     * Filament command buffer.
     */
    internal fun abandonStalledEngineOnDestroy() {
        teardownAbandoned = true
        drawn.clear()
        ownedDrawnGeometryTracker.clear()
        preparedStaticCandidateCache.clear()
        readyAttachmentsVersion++
        animatedDrawnIds.clear()
        flexDrawnIds.clear()
        texAnimDrawnIds.clear()
        cpuSkinRequiredIds.clear()
        hasPendingStreams = false
        lastMaterialCompletionVersion = -1L
        lastLegacyMaterialCompletionVersion = -1L
        beaconEntity = 0
        beaconFace = null
        beaconMaterial = null
        beaconUsesCustomFilamat = false
        avatarSilhouetteOverlays.clear()
        loadingAvatarSilhouetteMaterials.clear()
        avatarRevealCoordinator.clear()
        pendingRiggedAttachmentOwners.clear()
        avatarRenderer.clear()
        ownerTransformCache.clear()
        lightEntities.clear()
        lightFader.reset()
        lightSyncGate.invalidate()
        clearLightSyncScratch()
        particleBatches.clear()
        particleStepCoordinator.clear()
        particleStepBatches.clear()
        predictivePreloadCoordinator.clearWarmQueue()
        if (sharedPool.textureStreamer.onTexturePooled === sharedTexturePooledListener) {
            sharedPool.textureStreamer.onTexturePooled = null
        }
        gpuTextures.onBeforeDestroyTexture = null
        studioSkybox = null
        appliedColorGrading = null
        appliedColorGradingKey = null
        lastColorGradingInputChangeNanos = null
        waterPrimSyncCache.clear()
        refractionPassLeft = null
        refractionPassRight = null
        activeLocalProbeTexture = null
        activeLocalProbeSh = null
        reflections.shutdownWorkerOnly()
        studioLightEntity = null
        _studioLightThermalCapActive.value = false
        pendingHdrCapture.getAndSet(null)?.let { req ->
            req.cancelled.set(true)
            req.finish(null)
        }
        inFlightHdrResources.abandonAll()
        arCoreSceneLayer = null
        arCoreEglBridge?.release()
        arCoreEglBridge = null
        arCoreSessionActive = false
        arCoreConsecutiveTransferErrors = 0
        arCoreCustomProjection = null
        arCoreLightingOverrideActive = false
    }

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
        val WHITE_APPEARANCE = FaceAppearance(FaceAppearance.NULL_ID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f)
        val INVISIBLE_APPEARANCE = FaceAppearance(FaceAppearance.NULL_ID, floatArrayOf(1f, 1f, 1f, 0f), 1f, 1f, 0f)
        val HIGHLIGHT_TRANSPARENT_APPEARANCE = FaceAppearance(
            textureId = FaceAppearance.NULL_ID,
            color = floatArrayOf(1.0f, 0.12f, 0.12f, 0.45f),
            repeatU = 1f,
            repeatV = 1f,
            rotation = 0f,
            glow = 0.15f,
            fullbright = true,
        )
        val AVATAR_HEAD_FALLBACK = FaceAppearance(FaceAppearance.NULL_ID, floatArrayOf(0.84f, 0.67f, 0.56f, 1f), 1f, 1f, 0f)
        val AVATAR_SILHOUETTE_FALLBACK = FaceAppearance(FaceAppearance.NULL_ID, floatArrayOf(0.24f, 0.56f, 0.78f, 0.38f), 1f, 1f, 0f)
        val AVATAR_UPPER_FALLBACK = FaceAppearance(FaceAppearance.NULL_ID, floatArrayOf(0.30f, 0.44f, 0.58f, 1f), 1f, 1f, 0f)
        val AVATAR_LOWER_FALLBACK = FaceAppearance(FaceAppearance.NULL_ID, floatArrayOf(0.22f, 0.26f, 0.34f, 1f), 1f, 1f, 0f)
        val AVATAR_EYES_FALLBACK = FaceAppearance(FaceAppearance.NULL_ID, floatArrayOf(0.92f, 0.93f, 0.95f, 1f), 1f, 1f, 0f)
        val AVATAR_SKIN_PBR = LitMaterial.AVATAR_SKIN_PBR
        val LEGACY_PRIM_PBR = LitMaterial.LEGACY_PRIM_PBR
    }
}
