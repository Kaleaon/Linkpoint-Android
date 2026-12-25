package app.linkpoint.viewer.world

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.image.J2kHeader
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureOps
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FilamentEngineWorkload
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.composeTrsMatrix
import app.linkpoint.viewer.MemoryBudgetProfile
import com.google.android.filament.Box
import com.google.android.filament.Camera
import com.google.android.filament.ColorGrading
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndexBuffer
import com.google.android.filament.IndirectLight
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.SwapChain
import com.google.android.filament.Texture
import com.google.android.filament.ToneMapper
import com.google.android.filament.VertexBuffer
import com.google.android.filament.View
import com.google.android.filament.Viewport
import com.google.android.filament.filamat.MaterialBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.Executor
import kotlin.math.max

/**
 * Isolated, lifecycle-managed Filament renderer powering the shared AR Spatial Inspector.
 *
 * - Runs inside [FilamentEngineWorkload.BUILD_STUDIO] arena ceilings and [MemoryBudgetProfile]
 *   limits so inspecting large linksets or multi-LOD meshes never causes OOM on mid-tier devices.
 * - Supports both 6DoF ARCore passthrough (camera background quad, shadow-catcher ground plane,
 *   cyan placement ring, 3D metric bounds wireframe, and Environmental HDR Live Light Match) and
 *   an interactive 3D orbit studio fallback with a procedural metric floor grid when ARCore is
 *   unavailable or camera permission is denied.
 * - Renders Offline Build Studio linksets, converted `LLMesh` packages across all 4 LODs, and
 *   cloned in-world `SimObject` linksets with cached textures.
 */
class ArSpatialInspectorRenderer(
    private val context: Context,
    private val subject: ArSpatialInspectorSubject,
    deviceTier: DeviceTier,
    private val memoryBudgetProfile: MemoryBudgetProfile,
    private val assetCacheManager: AssetCacheManager? = null,
    private val gridKey: String = GridCacheKey.DEFAULT,
    requestedFilamentApi: FilamentBackendApi = FilamentBackendApi.OPENGL_ES,
    filamentApiPreference: FilamentGraphicsApi = FilamentGraphicsApi.AUTO,
    private val onTrackingStatusChanged: ((ArCoreTrackingStatus) -> Unit)? = null,
    private val onArSessionFailed: ((String) -> Unit)? = null,
) : SurfaceHolder.Callback,
    Choreographer.FrameCallback,
    RenderMemoryTrimmable {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val loadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var deviceTier: DeviceTier = deviceTier

    @Volatile
    private var started: Boolean = false

    @Volatile
    private var paused: Boolean = false

    @Volatile
    private var destroyed: Boolean = false

    @Volatile
    private var arModeRequested: Boolean = false

    @Volatile
    private var liveLightMatchRequested: Boolean = true

    @Volatile
    private var showBoundsOverlay: Boolean = true

    @Volatile
    private var activeLod: ArSpatialMeshLod = ArSpatialMeshLod.HIGH

    @Volatile
    private var subjectScaleRequested: Float =
        ArCoreCoordinateBridge.computeTabletopAutoFitScale(subject.boundsSizeMeters)

    @Volatile
    private var subjectGeometryDirty: Boolean = true

    @Volatile
    private var lightingDirty: Boolean = true

    @Volatile
    private var arResetAnchorRequested: Boolean = false

    @Volatile
    private var pendingTapX: Float = Float.NaN

    @Volatile
    private var pendingTapY: Float = Float.NaN

    @Volatile
    private var cameraState: BuildStudioCameraState = defaultOrbitCameraFor(subject)

    private val pendingTrim = PendingTrimSignal()
    private val trimDispatcher = RenderThreadTrimDispatcher(
        pendingTrim = pendingTrim,
        mainHandler = mainHandler,
        isStarted = { started && !paused && frameScheduled },
        isDestroyed = { destroyed },
        onDrainStopped = { drainPendingTrim(fromStoppedHandler = true) },
    )

    private val engineInitResult: FilamentEngineInitResult<Engine> = createFilamentEngineWithFallback(
        requestedApi = requestedFilamentApi,
        createEngine = { api ->
            FilamentEngineConfigFactory.createEngine(
                api = api,
                deviceTier = deviceTier,
                memoryBudgetProfile = memoryBudgetProfile,
                workload = FilamentEngineWorkload.BUILD_STUDIO,
                isSoftwareOpenGlEs = api == FilamentBackendApi.OPENGL_ES &&
                    !RenderBackendProbe.isPostProcessingSupportedOnOpenGlEs(context, allowEglProbe = false),
            )
        },
        onVulkanInitFailed = { t ->
            RenderBackendProbe.recordVulkanInitFailureAutoFallback(
                context = context,
                filamentApiPreference = filamentApiPreference,
                error = t,
            )
            Log.w(TAG, "Filament Vulkan init failed in ArSpatialInspectorRenderer; falling back to OpenGL ES", t)
        },
    )
    private val engine: Engine = engineInitResult.engine
    val activeFilamentApi: FilamentBackendApi = engineInitResult.activeApi

    private val postProcessingSupported: Boolean =
        activeFilamentApi != FilamentBackendApi.OPENGL_ES ||
            RenderBackendProbe.isPostProcessingSupportedOnOpenGlEs(context, allowEglProbe = false)
    private val litMaterialSupported: Boolean = postProcessingSupported

    private var renderer: Renderer? = null
    private var scene: Scene? = null
    private var view: View? = null
    private var cameraEntity: Int = 0
    private var camera: Camera? = null
    private var materials: Materials? = null
    private var colorGrading: ColorGrading? = null
    private val lightingRig = OfflineStudioLightingRig()
    private var arHdrIndirectLight: IndirectLight? = null
    private var arLightingOverrideActive: Boolean = false

    private var arCoreEglBridge: ArCoreEglFrameBridge? = null
    private var arCoreSceneLayer: ArCoreFilamentSceneLayer? = null
    private var arCoreSessionActive: Boolean = false
    private var lastReportedTracking: ArCoreTrackingStatus = ArCoreTrackingStatus.INACTIVE
    private var lastFrameNanos: Long = 0L

    private val gridEntities = ArrayList<Int>()
    private val gridFaces = ArrayList<GpuFace>()
    private var gridAttached: Boolean = false

    private val subjectEntities = ArrayList<Int>()
    private val subjectFaces = ArrayList<GpuFace>()
    private var boundsBoxEntity3d: Int = 0
    private var boundsBoxVb3d: VertexBuffer? = null
    private var boundsBoxIb3d: IndexBuffer? = null
    private var boundsBoxMi3d: MaterialInstance? = null
    private var boundsBoxAttached3d: Boolean = false

    private val supportsSrgbTextureUpload: Boolean = runCatching {
        Texture.isTextureFormatSupported(engine, Texture.InternalFormat.SRGB8_A8)
    }.getOrDefault(false)
    private val stagingBufferPool = DressingRoomStagingBufferPool()
    private val uploadedTextures = DressingRoomTextureCache<Texture>(supportsSrgbTextureUpload)
    private val textureBudgetController = BuildStudioTextureBudgetController(uploadedTextures)
    private val textureLoadQueue = BuildStudioTextureLoadQueue()
    private val trimCoordinator = BuildStudioTrimCoordinator(textureBudgetController)
    private var textureLoadJob: Job? = null

    @Volatile
    private var attachedSurface: SurfaceView? = null
    private var attachedHolder: SurfaceHolder? = null
    private var width: Int = 1
    private var height: Int = 1

    @Volatile
    private var frameScheduled: Boolean = false

    private val pendingSwapChainDrainRunnable: Runnable = Runnable {
        if (!destroyed) {
            val _ = swapChainCoordinator.drainPending()
        }
    }
    private val swapChainCoordinator: SwapChainLifecycleCoordinator<SwapChain> = SwapChainLifecycleCoordinator(
        flushAndWait = { timeoutNanos -> engine.flushAndWait(timeoutNanos) },
        destroySwapChain = { sc -> engine.destroySwapChain(sc) },
        scheduleDeferredDrain = { delayMs ->
            mainHandler.removeCallbacks(pendingSwapChainDrainRunnable)
            val _ = mainHandler.postDelayed(pendingSwapChainDrainRunnable, delayMs)
        },
        cancelDeferredDrain = {
            mainHandler.removeCallbacks(pendingSwapChainDrainRunnable)
        },
    )

    init {
        val targetApi = if (activeFilamentApi == FilamentBackendApi.VULKAN) {
            MaterialBuilder.TargetApi.VULKAN
        } else {
            MaterialBuilder.TargetApi.OPENGL
        }
        renderer = engine.createRenderer()
        scene = engine.createScene()
        view = engine.createView()
        cameraEntity = EntityManager.get().create()
        camera = engine.createCamera(cameraEntity)
        materials = Materials(
            engine = engine,
            context = context,
            deferOptionalMaterials = true,
            targetApi = targetApi,
            deviceTier = deviceTier,
        )
        view?.apply {
            this.scene = this@ArSpatialInspectorRenderer.scene
            this.camera = this@ArSpatialInspectorRenderer.camera
            isPostProcessingEnabled = postProcessingSupported
            isScreenSpaceRefractionEnabled = postProcessingSupported
            if (postProcessingSupported) {
                colorGrading = ColorGrading.Builder()
                    .toneMapper(ToneMapper.ACES())
                    .build(engine)
                this.colorGrading = this@ArSpatialInspectorRenderer.colorGrading
            }
        }
        applyStudioLighting()
        buildFloorGrid()
        build3dFallbackBoundsWireframe()
        enqueueSubjectTextures()
    }

    fun attach(surfaceView: SurfaceView) {
        if (destroyed) return
        if (attachedSurface === surfaceView) return
        attachedHolder?.removeCallback(this)
        attachedSurface = surfaceView
        val holder = surfaceView.holder
        attachedHolder = holder
        holder.addCallback(this)
        val surface = holder.surface
        if (surface != null && surface.isValid) {
            width = surfaceView.width.coerceAtLeast(1)
            height = surfaceView.height.coerceAtLeast(1)
            recreateSwapChain(holder)
        }
        started = true
        scheduleNextFrame()
    }

    fun setPaused(paused: Boolean) {
        this.paused = paused
        if (paused) {
            cancelScheduledFrame()
            deactivateArCoreSession()
            trimDispatcher.onStopped()
        } else if (started && !destroyed) {
            scheduleNextFrame()
        }
    }

    fun setArModeEnabled(enabled: Boolean) {
        if (arModeRequested == enabled) return
        arModeRequested = enabled
        lightingDirty = true
        if (!enabled) {
            deactivateArCoreSession()
        }
    }

    fun setSubjectScale(scale: Float) {
        val clamped = ArCoreCoordinateBridge.clampSubjectScale(scale)
        subjectScaleRequested = clamped
        arCoreEglBridge?.setSubjectScale(clamped)
    }

    fun setSelectedLod(lod: ArSpatialMeshLod) {
        if (activeLod == lod) return
        activeLod = lod
        subjectGeometryDirty = true
    }

    fun setLiveLightMatchEnabled(enabled: Boolean) {
        if (liveLightMatchRequested == enabled) return
        liveLightMatchRequested = enabled
        if (!enabled) {
            arCoreEglBridge?.resetLightSmoother()
            lightingDirty = true
        }
    }

    fun setShowBoundsOverlay(visible: Boolean) {
        showBoundsOverlay = visible
    }

    fun requestTapAnchor(screenX: Float, screenY: Float) {
        if (!screenX.isFinite() || !screenY.isFinite()) return
        pendingTapX = screenX
        pendingTapY = screenY
    }

    fun adjustAnchorYaw(deltaYawRad: Float) {
        if (!deltaYawRad.isFinite()) return
        if (arModeRequested) {
            arCoreEglBridge?.adjustAnchorYaw(deltaYawRad)
        } else {
            cameraState = cameraState.orbit(deltaYawRad, 0f)
        }
    }

    fun orbit3dCamera(deltaX: Float, deltaY: Float) {
        if (!deltaX.isFinite() || !deltaY.isFinite()) return
        cameraState = cameraState.orbit(deltaX, deltaY)
    }

    fun zoom3dCamera(pinchRatio: Float) {
        if (!pinchRatio.isFinite() || pinchRatio <= 0f) return
        cameraState = cameraState.zoom(pinchRatio)
    }

    fun reset3dCamera() {
        cameraState = defaultOrbitCameraFor(subject)
    }

    fun requestReanchor() {
        arResetAnchorRequested = true
    }

    override fun trimMemory(tier: MemoryTrimTier) {
        trimDispatcher.requestTrim(tier)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        if (destroyed) return
        recreateSwapChain(holder)
        scheduleNextFrame()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (destroyed) return
        this.width = width.coerceAtLeast(1)
        this.height = height.coerceAtLeast(1)
        if (swapChainCoordinator.windowSwapChain == null) {
            recreateSwapChain(holder)
        }
        updateViewportAndProjection()
        scheduleNextFrame()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        if (destroyed) return
        swapChainCoordinator.onSurfaceDestroyed()
        trimDispatcher.onStopped()
    }

    override fun doFrame(frameTimeNanos: Long) {
        frameScheduled = false
        if (destroyed || !started || paused) return
        val dt = if (lastFrameNanos > 0L) {
            ((frameTimeNanos - lastFrameNanos) / 1_000_000_000.0).toFloat().coerceIn(0.001f, 0.1f)
        } else {
            0.016f
        }
        lastFrameNanos = frameTimeNanos

        drainPendingTrim(fromStoppedHandler = false)
        val _ = swapChainCoordinator.drainPending()
        if (subjectGeometryDirty) {
            subjectGeometryDirty = false
            rebuildSubjectGeometry()
        }

        val swapChain = swapChainCoordinator.windowSwapChain
        val activeRenderer = renderer
        val activeView = view
        if (swapChain != null && activeRenderer != null && activeView != null) {
            val _ = trimCoordinator.reloadEvictedTexturesIfNeeded(
                hasValidSwapChain = true,
                isLoadRunning = textureLoadJob?.isActive == true || textureLoadQueue.isBatchRunning,
                startTextureLoad = ::enqueueSubjectTextures,
            )
            if (arModeRequested) {
                stepArCoreFrame(dt)
            } else {
                step3dOrbitStudioFrame()
            }
            if (activeRenderer.beginFrame(swapChain, frameTimeNanos)) {
                activeRenderer.render(activeView)
                activeRenderer.endFrame()
            }
        }
        scheduleNextFrame()
    }

    fun destroy() {
        if (destroyed) return
        destroyed = true
        started = false
        cancelScheduledFrame()
        trimDispatcher.cancel()
        textureLoadQueue.clear()
        textureLoadJob?.cancel()
        textureLoadJob = null
        loadScope.cancel()
        stagingBufferPool.close()
        mainHandler.removeCallbacks(pendingSwapChainDrainRunnable)
        attachedHolder?.removeCallback(this)
        attachedHolder = null
        attachedSurface?.holder?.removeCallback(this)
        attachedSurface = null

        deactivateArCoreSession()
        arCoreSceneLayer?.destroy()
        arCoreSceneLayer = null

        val _ = destroyFilamentRendererBounded(
            timeoutNanos = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
            flushAndWait = { ns -> engine.flushAndWait(ns) },
            hasAnySwapChain = { swapChainCoordinator.hasAnySwapChain },
            onInitialFlushTimeout = { waitedNanos ->
                Log.w(TAG, "Filament flushAndWait($waitedNanos ns) timed out during AR inspector destroy")
            },
            onPostSwapChainFlushTimeout = { waitedNanos ->
                Log.w(TAG, "Filament post-swapchain flushAndWait($waitedNanos ns) timed out during AR inspector destroy")
            },
            destroySceneResources = {
                clearSubjectGeometry()
                clearFloorGrid()
                clear3dFallbackBoundsWireframe()
                clearArHdrIndirectLight()
                lightingRig.destroy(engine, scene)
                val _ = textureBudgetController.evictAll(
                    onBeforeDestroyTexture = { tex -> materials?.onBeforeDestroyTexture(tex, null) },
                    destroyTexture = { tex -> engine.destroyTexture(tex) },
                )
                materials?.destroy()
                materials = null
                view?.colorGrading = null
                colorGrading?.let { engine.destroyColorGrading(it) }
                colorGrading = null
                true
            },
            abandonResourcesCpuOnly = {
                subjectEntities.clear()
                subjectFaces.clear()
                gridEntities.clear()
                gridFaces.clear()
                boundsBoxEntity3d = 0
                boundsBoxVb3d = null
                boundsBoxIb3d = null
                boundsBoxMi3d = null
                arHdrIndirectLight = null
                textureBudgetController.clearCpuOnly()
                lightingRig.abandonCpuOnly()
                colorGrading = null
                materials = null
            },
            destroyAllSwapChains = { swapChainCoordinator.destroyAll() },
            abandonAllSwapChains = { swapChainCoordinator.abandonAll() },
            releaseScratchBuffers = { Geometry.releaseScratchBuffers() },
            destroyEngineAndCoreHandles = {
                view?.let {
                    it.scene = null
                    it.camera = null
                    engine.destroyView(it)
                }
                view = null
                scene?.let { engine.destroyScene(it) }
                scene = null
                renderer?.let { engine.destroyRenderer(it) }
                renderer = null
                if (cameraEntity != 0) {
                    if (camera != null) {
                        engine.destroyCameraComponent(cameraEntity)
                        camera = null
                    }
                    EntityManager.get().destroy(cameraEntity)
                    cameraEntity = 0
                }
                engine.destroy()
            },
            onAbandonStalledBackend = { stage ->
                view = null
                scene = null
                renderer = null
                camera = null
                cameraEntity = 0
                Log.e(TAG, "Abandoned stalled Filament teardown in ArSpatialInspectorRenderer at $stage")
            },
        )
    }

    private fun scheduleNextFrame() {
        if (destroyed || !started || paused || frameScheduled) return
        frameScheduled = true
        Choreographer.getInstance().postFrameCallback(this)
    }

    private fun cancelScheduledFrame() {
        if (frameScheduled) {
            Choreographer.getInstance().removeFrameCallback(this)
            frameScheduled = false
        }
    }

    private fun recreateSwapChain(holder: SurfaceHolder) {
        val surface = holder.surface
        if (surface == null || !surface.isValid) return
        val _ = swapChainCoordinator.onSurfaceCreated {
            if (destroyed || !surface.isValid) {
                null
            } else {
                engine.createSwapChain(surface)
            }
        }
        updateViewportAndProjection()
    }

    private fun updateViewportAndProjection() {
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        view?.viewport = Viewport(0, 0, w, h)
        if (!arModeRequested) {
            val aspect = w.toDouble() / h.toDouble()
            camera?.setProjection(
                BuildStudioCameraState.DEFAULT_FOV_DEGREES.toDouble(),
                aspect,
                NEAR_PLANE_3D_METERS.toDouble(),
                FAR_PLANE_3D_METERS.toDouble(),
                Camera.Fov.VERTICAL,
            )
        }
    }

    private fun step3dOrbitStudioFrame() {
        val sc = scene ?: return
        setFloorGridVisible(true)
        if (lightingDirty) {
            lightingDirty = false
            clearArHdrIndirectLight()
            arLightingOverrideActive = false
            applyStudioLighting()
        }
        sc.skybox = lightingRig.skybox
        renderer?.clearOptions = Renderer.ClearOptions().apply {
            clear = false
            clearColor = doubleArrayOf(0.0, 0.0, 0.0, 1.0)
            discard = true
        }
        update3dFallbackBoundsWireframe()
        updateViewportAndProjection()
        applyStudioCameraLookAt(
            camera = camera,
            eye = cameraState.eyePosition(),
            target = cameraState.targetPosition(),
        )
    }

    private fun stepArCoreFrame(dt: Float) {
        val sc = scene ?: return

        setFloorGridVisible(false)
        set3dBoundsWireframeVisible(false)
        sc.skybox = null
        renderer?.clearOptions = Renderer.ClearOptions().apply {
            clear = true
            clearColor = doubleArrayOf(0.0, 0.0, 0.0, 1.0)
            discard = true
        }

        val bridge = arCoreEglBridge ?: ArCoreEglFrameBridge(
            context = context,
            minScale = ArCoreCoordinateBridge.MIN_SUBJECT_SCALE,
            maxScale = ArCoreCoordinateBridge.MAX_SUBJECT_SCALE,
            defaultAnchorDistanceMeters = ArCoreCoordinateBridge.DEFAULT_TABLETOP_ANCHOR_DISTANCE_METERS,
        ).also {
            it.setSubjectScale(subjectScaleRequested)
            arCoreEglBridge = it
        }
        if (!bridge.isReady) {
            val startResult = bridge.ensureStartedBounded(
                initialWidth = width,
                initialHeight = height,
                lightEstimationEnabled = liveLightMatchRequested,
            )
            if (startResult is ArCoreBridgeStepResult.Failed) {
                deactivateArCoreSession()
                arModeRequested = false
                onArSessionFailed?.invoke(startResult.message)
                return
            }
            if (!bridge.isReady) {
                return
            }
        }

        val layer = arCoreSceneLayer ?: ArCoreFilamentSceneLayer(
            context = context,
            engine = engine,
            scene = sc,
            flatMaterialProvider = { materials?.flat },
        ).also { arCoreSceneLayer = it }

        if (!layer.ensureInitialized(
                cameraTextureId = bridge.cameraTextureId,
                initialWidth = bridge.activeStreamWidth,
                initialHeight = bridge.activeStreamHeight,
            )
        ) {
            deactivateArCoreSession()
            arModeRequested = false
            onArSessionFailed?.invoke("ARCore Filament scene layer unavailable")
            return
        }

        if (!arCoreSessionActive) {
            layer.setVisible(true)
            enableKeyLightShadows(true)
            arCoreSessionActive = true
        }

        val displayRotation = attachedSurface?.display?.rotation ?: Surface.ROTATION_0
        val resetRequested = arResetAnchorRequested
        if (resetRequested) {
            arResetAnchorRequested = false
        }
        val tapX = pendingTapX
        val tapY = pendingTapY
        if (tapX.isFinite() && tapY.isFinite()) {
            pendingTapX = Float.NaN
            pendingTapY = Float.NaN
        }

        val (nearPlane, farPlane) = ArCoreCoordinateBridge.computeSubjectNearFarPlanes(
            subjectScale = subjectScaleRequested,
            subjectRadiusMeters = subject.boundingRadiusMeters,
        )

        val stepResult = bridge.stepFrameBounded(
            displayRotation = displayRotation,
            viewportWidth = width,
            viewportHeight = height,
            near = nearPlane,
            far = farPlane,
            dtSeconds = dt,
            extractLightEstimate = liveLightMatchRequested,
            resetAnchor = resetRequested,
            tapX = tapX,
            tapY = tapY,
            resetScale = subjectScaleRequested,
        )

        val payload = ArCorePassthroughSession.handleBridgeStepResult(
            result = stepResult,
            onTeardownAndDisable = {
                deactivateArCoreSession()
                arModeRequested = false
            },
            onSessionError = { message ->
                onArSessionFailed?.invoke(message)
            },
        ) ?: return

        payload.acquiredBuffer?.let { acquired ->
            val _ = layer.submitCameraHardwareBuffer(
                hardwareBuffer = acquired.hardwareBuffer,
                width = acquired.width,
                height = acquired.height,
                releaseExecutor = bridge.bufferReleaseExecutor,
                onReleased = Runnable { acquired.release() },
            )
        }

        val snapshot = payload.snapshot
        if (snapshot.trackingStatus != lastReportedTracking) {
            lastReportedTracking = snapshot.trackingStatus
            val statusToReport = snapshot.trackingStatus
            val _ = mainHandler.post { onTrackingStatusChanged?.invoke(statusToReport) }
        }

        layer.updateCameraBackgroundUvs(snapshot.transformedUvCoords)
        layer.updateSubjectAnchorVisuals(
            subjectBasePos = Vec3.ZERO,
            subjectFootprintRadiusMeters = subject.footprintRadiusMeters,
            subjectScale = snapshot.subjectScale,
            isAnchored = snapshot.isAnchored,
            hasDetectedPlane = snapshot.hasDetectedPlane,
        )
        layer.updateBoundingBoxOverlay(
            visible = showBoundsOverlay,
            subjectBasePos = Vec3.ZERO,
            boundsSizeMeters = subject.boundsSizeMeters,
        )

        val modelMatrix = ArCoreCoordinateBridge.computeSubjectCameraModelMatrix(
            cameraMatrixAr = snapshot.cameraPoseMatrixAr,
            anchorMatrixAr = snapshot.anchorMatrixAr,
            subjectBasePos = Vec3.ZERO,
            yawOffsetRad = snapshot.anchorYawOffsetRad,
            subjectScale = snapshot.subjectScale,
        )
        val projMatrix = ArCoreCoordinateBridge.floatMatrixToDouble(snapshot.projectionMatrixAr)
        camera?.setModelMatrix(modelMatrix)
        camera?.setCustomProjection(projMatrix, nearPlane.toDouble(), farPlane.toDouble())

        if (liveLightMatchRequested) {
            val estimate = snapshot.lightEstimate
            if (estimate != null) {
                applyArCoreHdrLightEstimate(estimate)
            }
        } else if (arLightingOverrideActive || lightingDirty) {
            lightingDirty = false
            clearArHdrIndirectLight()
            arLightingOverrideActive = false
            applyStudioLighting()
            sc.skybox = null
            enableKeyLightShadows(true)
        }
    }

    private fun deactivateArCoreSession() {
        arCoreEglBridge?.release()
        arCoreEglBridge = null
        arCoreSceneLayer?.setVisible(false)
        arCoreSessionActive = false
        if (lastReportedTracking != ArCoreTrackingStatus.INACTIVE) {
            lastReportedTracking = ArCoreTrackingStatus.INACTIVE
            val _ = mainHandler.post { onTrackingStatusChanged?.invoke(ArCoreTrackingStatus.INACTIVE) }
        }
        if (arLightingOverrideActive) {
            clearArHdrIndirectLight()
            arLightingOverrideActive = false
            lightingDirty = true
        }
    }

    private fun applyStudioLighting() {
        lightingRig.apply(
            engine = engine,
            scene = scene,
            materials = materials,
            preset = DressingRoomLightingPreset.SOFT_STUDIO,
        )
    }

    private fun enableKeyLightShadows(enabled: Boolean) {
        val keyEntity = lightingRig.keyLightEntity
        if (keyEntity == 0) return
        val lm = engine.lightManager
        val inst = lm.getInstance(keyEntity)
        if (inst != 0) {
            lm.setShadowCaster(inst, enabled)
        }
    }

    private fun applyArCoreHdrLightEstimate(estimate: ArCoreHdrLightEstimate) {
        val sc = scene ?: return
        val keyEntity = lightingRig.keyLightEntity
        if (keyEntity != 0) {
            val lm = engine.lightManager
            val inst = lm.getInstance(keyEntity)
            if (inst != 0) {
                lm.setDirection(inst, estimate.directionX, estimate.directionY, estimate.directionZ)
                lm.setColor(inst, estimate.colorR, estimate.colorG, estimate.colorB)
                lm.setIntensity(inst, estimate.intensityLux)
                lm.setShadowCaster(inst, true)
            }
        }
        val prev = arHdrIndirectLight
        val builder = IndirectLight.Builder()
            .irradiance(3, estimate.shCoefficients)
            .intensity(AR_INDIRECT_LIGHT_INTENSITY)
        lightingRig.reflectionsCubemap?.let { builder.reflections(it) }
        val next = builder.build(engine)
        sc.indirectLight = next
        arHdrIndirectLight = next
        if (prev != null) {
            engine.destroyIndirectLight(prev)
        }
        materials?.relight(
            Lighting(
                lightDir = floatArrayOf(-estimate.directionX, -estimate.directionY, -estimate.directionZ),
                lightColor = floatArrayOf(estimate.colorR, estimate.colorG, estimate.colorB),
                ambient = estimate.ambientRgb,
            ),
        )
        arLightingOverrideActive = true
    }

    private fun clearArHdrIndirectLight() {
        val prev = arHdrIndirectLight ?: return
        arHdrIndirectLight = null
        if (scene?.indirectLight === prev) {
            scene?.indirectLight = lightingRig.indirectLight
        }
        engine.destroyIndirectLight(prev)
    }

    private fun rebuildSubjectGeometry() {
        val sc = scene ?: return
        val mats = materials ?: return
        clearSubjectGeometry()
        val lighting = currentLighting()

        when (subject) {
            is ArSpatialInspectorSubject.OfflineBuild ->
                uploadPrimList(sc, mats, subject.prims, lighting)

            is ArSpatialInspectorSubject.WorldObject ->
                uploadPrimList(sc, mats, subject.prims, lighting)

            is ArSpatialInspectorSubject.MeshUpload ->
                uploadMeshUploadLod(sc, mats, subject, activeLod, lighting)
        }
    }

    private fun uploadPrimList(
        sc: Scene,
        mats: Materials,
        prims: List<ArSpatialRenderablePrim>,
        lighting: Lighting,
    ) {
        for (prim in prims) {
            val transform = composeTrsMatrix(
                prim.localPosition,
                prim.localRotation,
                prim.scale.x,
                prim.scale.y,
                prim.scale.z,
            )
            val primMesh = PrimVolume.build(prim.params)
            if (primMesh.faces.isEmpty()) continue
            primMesh.faces.forEachIndexed { faceIdx, meshFace ->
                val faceApp = prim.textures?.face(faceIdx) ?: DEFAULT_FACE_APPEARANCE
                val texId = faceApp.textureId.takeIf { it != FaceAppearance.NULL_ID }
                val meta = texId?.let { textureBudgetController.metadataFor(it) }
                val decision = resolveBuildStudioFaceDecision(
                    faceApp = faceApp,
                    textureHasAlpha = meta?.hasAlpha == true,
                    textureFullyTransparent = meta?.isFullyTransparent == true,
                    allowLit = litMaterialSupported,
                )
                if (decision.isHidden) return@forEachIndexed
                val gpuFace = Geometry.upload(engine, meshFace)
                val baseTex = texId?.let { textureBudgetController.colorTexture(it) }
                val baseNeedsSrgb = baseTex != null && textureBudgetController.colorRequiresShaderSrgbDecode
                val mi = buildMaterialInstance(mats, faceApp, decision, baseTex, baseNeedsSrgb, lighting)
                val entity = createSubjectEntity(sc, gpuFace, mi, transform, gpuFace.bounds)
                val _ = subjectEntities.add(entity)
                val _ = subjectFaces.add(gpuFace)
            }
        }
    }

    private fun uploadMeshUploadLod(
        sc: Scene,
        mats: Materials,
        meshSubject: ArSpatialInspectorSubject.MeshUpload,
        lod: ArSpatialMeshLod,
        lighting: Lighting,
    ) {
        val normalized = ArSpatialSubjectAdapter.decodeAndNormalizeMeshLod(
            llMeshBytes = meshSubject.llMeshBytes,
            lod = lod,
        ) ?: return
        val transform = composeTrsMatrix(
            normalized.translationOffset,
            Quat.IDENTITY,
            1f,
            1f,
            1f,
        )
        for (face in normalized.faces) {
            if (face.vertexCount == 0 || face.indices.isEmpty()) continue
            val gpuFace = Geometry.upload(engine, face)
            val mi = if (litMaterialSupported) {
                mats.faceLit(
                    app = DEFAULT_MESH_APPEARANCE,
                    texture = null,
                    baseTextureRequiresShaderSrgbDecode = false,
                )
            } else {
                mats.face(
                    app = DEFAULT_MESH_APPEARANCE,
                    texture = null,
                    blend = false,
                    light = lighting,
                    doubleSided = true,
                    outputLinear = postProcessingSupported,
                )
            }
            val entity = createSubjectEntity(sc, gpuFace, mi, transform, gpuFace.bounds)
            val _ = subjectEntities.add(entity)
            val _ = subjectFaces.add(gpuFace)
        }
    }

    private fun buildMaterialInstance(
        mats: Materials,
        faceApp: FaceAppearance,
        decision: BuildStudioFaceDecision,
        baseTex: Texture?,
        baseNeedsSrgbDecode: Boolean,
        lighting: Lighting,
    ): MaterialInstance = when (decision.shader) {
        WorldRenderOptimization.FilamentFaceShader.MASKED_LIT ->
            mats.faceLitMasked(
                app = faceApp,
                texture = baseTex,
                cutoff = decision.resolvedAlpha.alphaCutoff,
                baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
            )

        WorldRenderOptimization.FilamentFaceShader.BLEND_LIT ->
            mats.faceLitBlend(
                app = faceApp,
                texture = baseTex,
                baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
            )

        WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_LIT ->
            mats.faceLitRefract(
                app = faceApp,
                texture = baseTex,
                baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
            )

        WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT ->
            mats.faceLit(
                app = faceApp,
                texture = baseTex,
                baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
            )

        WorldRenderOptimization.FilamentFaceShader.UNLIT_MASK ->
            mats.face(
                app = faceApp,
                texture = baseTex,
                blend = false,
                light = lighting,
                doubleSided = true,
                outputLinear = postProcessingSupported,
                masked = true,
                cutoff = decision.resolvedAlpha.alphaCutoff,
                baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
            )

        WorldRenderOptimization.FilamentFaceShader.UNLIT_BLEND ->
            mats.face(
                app = faceApp,
                texture = baseTex,
                blend = true,
                light = lighting,
                doubleSided = true,
                outputLinear = postProcessingSupported,
                baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
            )

        WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE,
        WorldRenderOptimization.FilamentFaceShader.HIDDEN,
        -> mats.face(
            app = faceApp,
            texture = baseTex,
            blend = false,
            light = lighting,
            doubleSided = true,
            outputLinear = postProcessingSupported,
            baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
        )
    }

    private fun createSubjectEntity(
        sc: Scene,
        gpuFace: GpuFace,
        mi: MaterialInstance,
        transform: FloatArray,
        bounds: Box,
    ): Int {
        val entity = EntityManager.get().create()
        RenderableManager.Builder(1)
            .boundingBox(bounds)
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, gpuFace.vb, gpuFace.ib, 0, gpuFace.indexCount)
            .material(0, mi)
            .culling(false)
            .castShadows(true)
            .receiveShadows(true)
            .build(engine, entity)
        val tm = engine.transformManager
        tm.create(entity)
        val ti = tm.getInstance(entity)
        if (ti != 0) {
            tm.setTransform(ti, transform)
        }
        sc.addEntity(entity)
        return entity
    }

    private fun clearSubjectGeometry() {
        val sc = scene
        val em = EntityManager.get()
        for (entity in subjectEntities) {
            sc?.remove(entity)
            engine.destroyEntity(entity)
            em.destroy(entity)
        }
        subjectEntities.clear()
        for (face in subjectFaces) {
            face.destroy(engine)
        }
        subjectFaces.clear()
    }

    private fun buildFloorGrid() {
        val sc = scene ?: return
        val mats = materials ?: return
        clearFloorGrid()
        val gridMeshes = StudioFloorGridGeometry.build()
        val identity = composeTrsMatrix(Vec3.ZERO, Quat.IDENTITY, 1f, 1f, 1f)
        val lighting = currentLighting()
        addGridMesh(sc, mats, gridMeshes.minorLines, GRID_MINOR_COLOR, lighting, identity)
        addGridMesh(sc, mats, gridMeshes.majorLines, GRID_MAJOR_COLOR, lighting, identity)
        addGridMesh(sc, mats, gridMeshes.xAxis, GRID_X_AXIS_COLOR, lighting, identity)
        addGridMesh(sc, mats, gridMeshes.yAxis, GRID_Y_AXIS_COLOR, lighting, identity)
        gridAttached = true
    }

    private fun addGridMesh(
        sc: Scene,
        mats: Materials,
        face: MeshFace,
        color: FloatArray,
        lighting: Lighting,
        transform: FloatArray,
    ) {
        if (face.vertexCount == 0 || face.indices.isEmpty()) return
        val gpuFace = Geometry.upload(engine, face)
        val mi = mats.face(
            app = FaceAppearance(
                textureId = FaceAppearance.NULL_ID,
                color = color,
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
                fullbright = true,
            ),
            texture = null,
            blend = color[3] < 0.99f,
            light = lighting,
            doubleSided = true,
            outputLinear = postProcessingSupported,
        )
        val entity = EntityManager.get().create()
        RenderableManager.Builder(1)
            .boundingBox(Box(0f, 0f, 0f, 16f, 16f, 0.25f))
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, gpuFace.vb, gpuFace.ib, 0, gpuFace.indexCount)
            .material(0, mi)
            .culling(false)
            .castShadows(false)
            .receiveShadows(false)
            .build(engine, entity)
        val tm = engine.transformManager
        tm.create(entity)
        val ti = tm.getInstance(entity)
        if (ti != 0) {
            tm.setTransform(ti, transform)
        }
        sc.addEntity(entity)
        val _ = gridEntities.add(entity)
        val _ = gridFaces.add(gpuFace)
    }

    private fun setFloorGridVisible(visible: Boolean) {
        val sc = scene ?: return
        if (visible == gridAttached) return
        for (entity in gridEntities) {
            if (visible) sc.addEntity(entity) else sc.remove(entity)
        }
        gridAttached = visible
    }

    private fun clearFloorGrid() {
        val sc = scene
        val em = EntityManager.get()
        for (entity in gridEntities) {
            sc?.remove(entity)
            engine.destroyEntity(entity)
            em.destroy(entity)
        }
        gridEntities.clear()
        for (face in gridFaces) {
            face.destroy(engine)
        }
        gridFaces.clear()
        gridAttached = false
    }

    private fun build3dFallbackBoundsWireframe() {
        val mats = materials ?: return
        val flatMat = mats.flat
        val inst = flatMat.createInstance()
        inst.setParameter("uColor", 0.54f, 0.92f, 1.0f, 0.85f)

        val positions = floatArrayOf(
            -0.5f, -0.5f, -0.5f,
            0.5f, -0.5f, -0.5f,
            0.5f, 0.5f, -0.5f,
            -0.5f, 0.5f, -0.5f,
            -0.5f, -0.5f, 0.5f,
            0.5f, -0.5f, 0.5f,
            0.5f, 0.5f, 0.5f,
            -0.5f, 0.5f, 0.5f,
        )
        val indices = shortArrayOf(
            0, 1, 1, 2, 2, 3, 3, 0,
            4, 5, 5, 6, 6, 7, 7, 4,
            0, 4, 1, 5, 2, 6, 3, 7,
        )
        val vb = VertexBuffer.Builder()
            .bufferCount(1)
            .vertexCount(8)
            .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, 12)
            .build(engine)
        val posBuf = ByteBuffer.allocateDirect(positions.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            val _ = put(positions)
            val _ = position(0)
        }
        vb.setBufferAt(engine, 0, posBuf)

        val ib = IndexBuffer.Builder()
            .indexCount(indices.size)
            .bufferType(IndexBuffer.Builder.IndexType.USHORT)
            .build(engine)
        val idxBuf = ByteBuffer.allocateDirect(indices.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer().apply {
            val _ = put(indices)
            val _ = position(0)
        }
        ib.setBuffer(engine, idxBuf)

        val entity = EntityManager.get().create()
        RenderableManager.Builder(1)
            .boundingBox(Box(0f, 0f, 0f, 0.5f, 0.5f, 0.5f))
            .geometry(0, RenderableManager.PrimitiveType.LINES, vb, ib, 0, indices.size)
            .material(0, inst)
            .culling(false)
            .castShadows(false)
            .receiveShadows(false)
            .build(engine, entity)
        engine.transformManager.create(entity)
        boundsBoxVb3d = vb
        boundsBoxIb3d = ib
        boundsBoxMi3d = inst
        boundsBoxEntity3d = entity
        boundsBoxAttached3d = false
    }

    private fun update3dFallbackBoundsWireframe() {
        if (!showBoundsOverlay) {
            set3dBoundsWireframeVisible(false)
            return
        }
        set3dBoundsWireframeVisible(true)
        if (boundsBoxEntity3d == 0) return
        val sx = subject.boundsSizeMeters.x.coerceAtLeast(0.01f)
        val sy = subject.boundsSizeMeters.y.coerceAtLeast(0.01f)
        val sz = subject.boundsSizeMeters.z.coerceAtLeast(0.01f)
        val transform = composeTrsMatrix(Vec3(0f, 0f, sz * 0.5f), Quat.IDENTITY, sx, sy, sz)
        val ti = engine.transformManager.getInstance(boundsBoxEntity3d)
        if (ti != 0) {
            engine.transformManager.setTransform(ti, transform)
        }
    }

    private fun set3dBoundsWireframeVisible(visible: Boolean) {
        val sc = scene ?: return
        if (boundsBoxEntity3d == 0 || visible == boundsBoxAttached3d) return
        if (visible) sc.addEntity(boundsBoxEntity3d) else sc.remove(boundsBoxEntity3d)
        boundsBoxAttached3d = visible
    }

    private fun clear3dFallbackBoundsWireframe() {
        if (boundsBoxEntity3d != 0) {
            scene?.remove(boundsBoxEntity3d)
            engine.destroyEntity(boundsBoxEntity3d)
            EntityManager.get().destroy(boundsBoxEntity3d)
            boundsBoxEntity3d = 0
        }
        boundsBoxVb3d?.let { engine.destroyVertexBuffer(it) }
        boundsBoxVb3d = null
        boundsBoxIb3d?.let { engine.destroyIndexBuffer(it) }
        boundsBoxIb3d = null
        boundsBoxMi3d?.let { engine.destroyMaterialInstance(it) }
        boundsBoxMi3d = null
        boundsBoxAttached3d = false
    }

    private fun enqueueSubjectTextures() {
        val caches = assetCacheManager ?: return
        val prims = when (subject) {
            is ArSpatialInspectorSubject.OfflineBuild -> subject.prims
            is ArSpatialInspectorSubject.WorldObject -> subject.prims
            is ArSpatialInspectorSubject.MeshUpload -> return
        }
        val ids = LinkedHashSet<UUID>()
        for (prim in prims) {
            val te = prim.textures ?: continue
            val defaultId = te.default.textureId
            if (defaultId != FaceAppearance.NULL_ID) {
                val _ = ids.add(defaultId)
            }
            for (faceIdx in 0 until MAX_PRIM_FACES) {
                val faceId = te.face(faceIdx).textureId
                if (faceId != FaceAppearance.NULL_ID) {
                    val _ = ids.add(faceId)
                }
            }
        }
        if (ids.isEmpty()) return
        val missingIds = textureBudgetController.selectMissingIdsToLoad(
            activeTextureIds = ids,
            deviceTier = deviceTier,
        )
        if (missingIds.isNotEmpty()) {
            val _ = textureLoadQueue.enqueue(missingIds)
        }
        if (!textureLoadQueue.isBatchRunning) {
            launchTextureBatch(caches)
        }
    }

    private fun launchTextureBatch(caches: AssetCacheManager) {
        if (destroyed || textureLoadJob?.isActive == true) return
        val currentTier = deviceTier
        val remainingSlots = textureBudgetController.remainingTextureSlots(currentTier)
        val remainingBytes = textureBudgetController.remainingDecodedBytes(currentTier)
        if (remainingSlots <= 0 || remainingBytes <= 0L) {
            textureLoadQueue.clearPending()
            return
        }
        val batch = textureLoadQueue.startNextBatch() ?: return
        val budget = DressingRoomTextureBudget.forDeviceTier(currentTier)
        val effectiveGrid = OfflineDressingRoomAssetLoader.resolveGridCacheKey(
            snapshotGridKey = "",
            fallbackGridKey = gridKey,
            gridCacheKeyResolver = GridCacheKey::sanitize,
        )
        textureLoadJob = loadScope.launch {
            var completed = false
            try {
                val decodedMap = LinkedHashMap<UUID, TextureData>()
                val missedIds = ArrayList<UUID>()
                val targetMax = budget.maxTextureDim.coerceAtLeast(64)
                var decodedBytes = 0L
                for (id in batch.ids) {
                    if (decodedMap.size >= remainingSlots || decodedBytes >= remainingBytes) break
                    val bytes = caches.readCachedBytesForGrid(effectiveGrid, CacheBucket.TEXTURES, "tex_$id")
                    if (bytes == null) {
                        val _ = missedIds.add(id)
                        continue
                    }
                    val decoded = try {
                        val discardLevels = J2kHeader.discardLevelsFor(bytes, targetMax)
                        val img = J2kDecoder.decode(
                            bytes = bytes,
                            discardLevels = discardLevels,
                            maxSourcePixels = budget.maxSourcePixels.coerceAtLeast(1L),
                        )
                        val sized = TextureOps.downsampleToMaxDimension(img, targetMax)
                        val topDown = TextureOps.toTopDownRgba(sized)
                        TextureData(
                            width = sized.width,
                            height = sized.height,
                            hasAlpha = topDown.hasAlpha,
                            levels = listOf(topDown.rgba),
                            isFullyTransparent = topDown.isFullyTransparent,
                            isTopDown = true,
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        null
                    }
                    if (decoded == null) {
                        val _ = missedIds.add(id)
                        continue
                    }
                    val texBytes = decoded.levels.sumOf { it.size.toLong() }
                    if (decodedBytes + texBytes > remainingBytes) break
                    decodedMap[id] = decoded
                    decodedBytes += texBytes
                }
                withContext(Dispatchers.Main) {
                    if (destroyed || !textureLoadQueue.isActiveBatch(batch)) return@withContext
                    val completedIds = LinkedHashSet<UUID>()
                    for (id in missedIds) {
                        textureBudgetController.markAttempted(id)
                        val _ = completedIds.add(id)
                    }
                    var uploadedCount = 0
                    if (decodedMap.isNotEmpty()) {
                        uploadedCount = textureBudgetController.commitDecodedTextures(
                            decoded = decodedMap,
                            deviceTier = deviceTier,
                        ) { texData, internalFormat ->
                            val rgba = texData.levels.firstOrNull() ?: return@commitDecodedTextures null
                            runCatching {
                                val tex = Texture.Builder()
                                    .width(texData.width)
                                    .height(texData.height)
                                    .levels(1)
                                    .sampler(Texture.Sampler.SAMPLER_2D)
                                    .format(internalFormat)
                                    .build(engine)
                                val buf = stagingBufferPool.acquire(rgba.size)
                                var handedToFilament = false
                                try {
                                    val _ = buf.put(rgba)
                                    val _ = buf.flip()
                                    tex.uploadImage(
                                        engine = engine,
                                        level = 0,
                                        buffer = buf,
                                        format = Texture.Format.RGBA,
                                        type = Texture.Type.UBYTE,
                                        callbackExecutor = DIRECT_CALLBACK_EXECUTOR,
                                        callback = Runnable { stagingBufferPool.release(buf) },
                                    )
                                    handedToFilament = true
                                    tex
                                } catch (e: Throwable) {
                                    if (!handedToFilament) {
                                        stagingBufferPool.release(buf)
                                    }
                                    engine.destroyTexture(tex)
                                    throw e
                                }
                            }.getOrNull()
                        }
                        for (id in decodedMap.keys) {
                            if (textureBudgetController.colorTexture(id) != null) {
                                val _ = completedIds.add(id)
                            }
                        }
                    }
                    val _ = textureLoadQueue.completeBatch(batch, completedIds)
                    completed = true
                    textureLoadJob = null
                    if (uploadedCount > 0) {
                        trimCoordinator.onTexturesUploaded()
                        subjectGeometryDirty = true
                    }
                    if (!destroyed && textureLoadQueue.hasPending) {
                        launchTextureBatch(caches)
                    }
                }
            } finally {
                if (!completed) {
                    textureLoadQueue.releaseBatch(batch)
                }
            }
        }
    }

    private fun drainPendingTrim(fromStoppedHandler: Boolean = false) {
        if (destroyed) return
        val tier = pendingTrim.consumeTier() ?: return
        val _ = executeArSpatialInspectorTrim(
            tier = tier,
            fromStoppedHandler = fromStoppedHandler,
            hasVisibleActiveSurface = started && !paused && swapChainCoordinator.windowSwapChain != null,
            trimCoordinator = trimCoordinator,
            textureBudgetController = textureBudgetController,
            textureLoadQueue = textureLoadQueue,
            trimDispatcher = trimDispatcher,
            cancelTextureLoad = {
                textureLoadQueue.clearPendingAndInFlight()
                textureLoadJob?.cancel()
                textureLoadJob = null
            },
            clearSubjectGeometry = ::clearSubjectGeometry,
            flushAndWait = {
                flushFilamentEngineBounded(
                    timeoutNanos = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
                    flushAndWait = { ns -> engine.flushAndWait(ns) },
                    onTimeout = { waitedNanos ->
                        Log.w(TAG, "Filament flushAndWait($waitedNanos ns) timed out during AR inspector trim ($tier)")
                    },
                )
            },
            onBeforeDestroyTexture = { tex ->
                materials?.onBeforeDestroyTexture(tex, null)
            },
            destroyTexture = { tex ->
                engine.destroyTexture(tex)
            },
            trimMaterials = { aggressive ->
                materials?.trimCaches(aggressive = aggressive)
            },
            reclaimRetiredMaterials = {
                val _ = materials?.reclaimUnusedRetired(emptySet())
            },
            clearStagingPool = {
                stagingBufferPool.clear()
            },
            releaseScratchBuffers = {
                Geometry.releaseScratchBuffers()
            },
            onAggressiveTrimCompleted = {
                if (arCoreSessionActive || arCoreEglBridge != null) {
                    deactivateArCoreSession()
                }
                clearArHdrIndirectLight()
                arLightingOverrideActive = false
                lightingDirty = true
            },
            markSceneGeometryDirty = {
                subjectGeometryDirty = true
            },
            requestActiveFrame = ::scheduleNextFrame,
        )
    }

    private fun currentLighting(): Lighting {
        val preset = DressingRoomLightingPreset.SOFT_STUDIO
        return Lighting(
            lightDir = floatArrayOf(-preset.keyDirection[0], -preset.keyDirection[1], -preset.keyDirection[2]),
            lightColor = preset.keyColor,
            ambient = preset.ambientSh,
        )
    }

    companion object {
        private const val TAG = "ArSpatialInspector"
        private const val NEAR_PLANE_3D_METERS = 0.05f
        private const val FAR_PLANE_3D_METERS = 500.0f
        private const val AR_INDIRECT_LIGHT_INTENSITY = 28_000f
        private const val MAX_PRIM_FACES = 9

        private val DIRECT_CALLBACK_EXECUTOR = Executor { r -> r.run() }

        private val DEFAULT_FACE_APPEARANCE = FaceAppearance(
            textureId = FaceAppearance.NULL_ID,
            color = floatArrayOf(0.82f, 0.84f, 0.88f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
            fullbright = false,
        )

        private val DEFAULT_MESH_APPEARANCE = FaceAppearance(
            textureId = FaceAppearance.NULL_ID,
            color = floatArrayOf(0.84f, 0.80f, 0.74f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
            fullbright = false,
        )

        private val GRID_MINOR_COLOR = floatArrayOf(0.32f, 0.36f, 0.42f, 0.40f)
        private val GRID_MAJOR_COLOR = floatArrayOf(0.48f, 0.54f, 0.62f, 0.65f)
        private val GRID_X_AXIS_COLOR = floatArrayOf(0.88f, 0.34f, 0.34f, 0.85f)
        private val GRID_Y_AXIS_COLOR = floatArrayOf(0.34f, 0.82f, 0.48f, 0.85f)

        internal fun defaultOrbitCameraFor(subject: ArSpatialInspectorSubject): BuildStudioCameraState {
            val center = Vec3(0f, 0f, subject.boundsSizeMeters.z * 0.5f)
            val radius = max(0.35f, subject.boundingRadiusMeters)
            return BuildStudioCameraState.reset().focusOn(center, radius)
        }
    }
}

internal fun <T : Any> executeArSpatialInspectorTrim(
    tier: MemoryTrimTier,
    fromStoppedHandler: Boolean,
    hasVisibleActiveSurface: Boolean,
    trimCoordinator: BuildStudioTrimCoordinator<T>,
    textureBudgetController: BuildStudioTextureBudgetController<T>,
    textureLoadQueue: BuildStudioTextureLoadQueue,
    trimDispatcher: RenderThreadTrimDispatcher,
    cancelTextureLoad: () -> Unit,
    clearSubjectGeometry: () -> Unit,
    flushAndWait: () -> Boolean,
    onBeforeDestroyTexture: (T) -> Unit,
    destroyTexture: (T) -> Unit,
    trimMaterials: (aggressive: Boolean) -> Unit,
    reclaimRetiredMaterials: () -> Unit,
    clearStagingPool: () -> Unit,
    releaseScratchBuffers: () -> Unit,
    onAggressiveTrimCompleted: () -> Unit,
    markSceneGeometryDirty: () -> Unit,
    requestActiveFrame: () -> Unit,
): BuildStudioTrimResult {
    val result = trimCoordinator.executeNormalTrim(
        cancelTextureLoad = cancelTextureLoad,
        clearPrimScene = clearSubjectGeometry,
        flushAndWait = flushAndWait,
        onBeforeDestroyTexture = onBeforeDestroyTexture,
        destroyTexture = destroyTexture,
        trimMaterials = { trimMaterials(tier.isAggressive) },
        reclaimRetiredMaterials = reclaimRetiredMaterials,
        clearStagingPool = clearStagingPool,
        clearSessionCaches = {},
        releaseScratchBuffers = releaseScratchBuffers,
        markSceneGeometryDirty = markSceneGeometryDirty,
        requestActiveFrameIfVisible = {
            if (!fromStoppedHandler && hasVisibleActiveSurface) {
                requestActiveFrame()
            }
        },
    )
    if (result.completed && tier.isAggressive) {
        onAggressiveTrimCompleted()
    }
    textureLoadQueue.retainAttempted(textureBudgetController.attemptedTextureIds)
    if (!result.completed) {
        val _ = trimDispatcher.scheduleRetry(tier)
    } else {
        trimDispatcher.resetRetries()
    }
    return result
}
