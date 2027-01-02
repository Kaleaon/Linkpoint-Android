package app.linkpoint.viewer.ui

import android.util.Log
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.world.FilamentBackendApi
import app.linkpoint.viewer.world.Materials
import app.linkpoint.viewer.world.MobileMaterialCompiler
import app.linkpoint.viewer.world.NativeGraphicsLoader
import app.linkpoint.viewer.world.PreparedMaterialPayload
import app.linkpoint.viewer.world.RenderBackendProbe
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.StagedMaterialPreloader
import app.linkpoint.viewer.world.VulkanCapabilityInfo
import app.linkpoint.viewer.world.WorldRenderEngine
import app.linkpoint.viewer.world.WorldRenderer
import kotlinx.coroutines.flow.MutableStateFlow

@Composable
fun WorldScreen(
    host: ViewerHost,
    isActive: Boolean = true,
    zenMode: Boolean = false,
    onToggleZen: () -> Unit = {},
    onFocusChat: () -> Unit = {},
    onOpenGraphicsSettings: () -> Unit = {},
    onOpenHudLayoutSettings: () -> Unit = {},
    onOpenMoreDestination: (String) -> Unit = {},
    onOpenWorldMap: () -> Unit = {},
    isSplitCockpitDocked: Boolean = false,
    isDesktopFloatersActive: Boolean = false,
    desktopFloaterFocused: Boolean = false,
    desktopModalOverlayOpen: Boolean = false,
    onOpenDockedPane: ((SplitCockpitPane) -> Unit)? = null,
    onOpenDesktopFloater: ((String) -> Unit)? = null,
    onToggleDesktopFloater: ((String) -> Unit)? = null,
    viewportFocusReturnNonce: Int = 0,
    onFirstViewportFrameReady: () -> Unit = {},
    desktopCameraHudVisible: Boolean? = null,
    hasDesktopTaskbar: Boolean = false,
    onToggleDesktopCameraHud: (() -> Unit)? = null,
    onDismissDesktopCameraHud: (() -> Unit)? = null,
    desktopCameraHudOverlayBridge: DesktopCameraHudOverlayBridge? = null,
    desktopDockedToolOverlayBridge: DesktopDockedToolOverlayBridge? = null,
    onHud2dEditLayoutModeChanged: ((Boolean) -> Unit)? = null,
    onSuppressWorldFloatingOverlaysChanged: ((Boolean) -> Unit)? = null,
) {
    val ctx = LocalContext.current.applicationContext
    val focusManager = LocalFocusManager.current
    val hostWindowView = LocalView.current
    val scope = rememberCoroutineScope()
    val persistedDesktopCameraHudVisible by host.desktopCameraHudVisible.collectAsStateWithLifecycle()
    val effectiveDesktopCameraHudVisible = desktopCameraHudVisible ?: persistedDesktopCameraHudVisible
    val effectiveToggleDesktopCameraHud = onToggleDesktopCameraHud ?: host::toggleDesktopCameraHudVisible
    val effectiveDismissDesktopCameraHud = onDismissDesktopCameraHud ?: {
        host.setDesktopCameraHudVisible(false)
    }
    val engineHostState = collectWorldEngineHostState(host)
    val audioSettings = engineHostState.audioSettings
    val renderEngineBackend = engineHostState.renderEngineBackend
    val filamentGraphicsApi = engineHostState.filamentGraphicsApi
    val renderEngineRetryNonce = engineHostState.renderEngineRetryNonce
    val renderBackendStatus = engineHostState.renderBackendStatus
    val engineHolder = remember { arrayOfNulls<WorldRenderEngine>(1) }
    val composedRendererHolder = remember { arrayOfNulls<WorldRenderEngine>(1) }
    var engineSelection by remember { mutableStateOf<Pair<WorldRenderEngine, RenderBackendStatus>?>(null) }
    val isActiveFlow = remember { MutableStateFlow(isActive) }
    SideEffect {
        isActiveFlow.value = isActive
    }

    LaunchedEffect(renderEngineBackend, filamentGraphicsApi, renderEngineRetryNonce) {
        var glesMajor = 3
        var glesMinor = 0
        var vulkanCapability = VulkanCapabilityInfo()
        var needsCorePreload = false
        var preFlightTargetApi = FilamentBackendApi.OPENGL_ES
        var resolvedFilamentApi: FilamentBackendApi? =
            if (renderEngineBackend == RenderEngineBackend.FILAMENT) {
                host.renderBackendStatus.value.activeFilamentApi
            } else {
                null
            }

        fun createSelection(
            requestedBackend: RenderEngineBackend,
            corePayloads: Map<String, PreparedMaterialPayload>?,
        ): Pair<WorldRenderEngine, RenderBackendStatus> {
            val previous = engineHolder[0]
            return RenderBackendProbe.createEngineWithFallback(
                requested = requestedBackend,
                context = ctx,
                session = host.session,
                meshes = host.meshes,
                textureFetcher = host.textures,
                sculpts = host.sculpts,
                materialFetcher = host.materials,
                legacyMaterialFetcher = host.legacyMaterials,
                animFetcher = host.animations,
                predictivePreloader = host.predictivePreloader,
                sharedResourcePool = host.sharedRenderPool,
                preloadedCorePayloads = corePayloads,
                deferOptionalMaterials = corePayloads != null,
                filamentApiPreference = filamentGraphicsApi,
                memoryBudgetProfile = host.memoryBudgetProfile,
                deviceTier = host.deviceTier,
                detectedGlesMajor = glesMajor,
                detectedGlesMinor = glesMinor,
                detectedVulkanCapability = vulkanCapability,
                audioPcmTapProvider = host.worldAudioPcmTapProvider,
                multiHudState = host.multiHudState,
                onHudStateMutated = host::onMultiHudStateMutated,
            ).also { (engine, _) ->
                bindSpatialPoseCallback(
                    engine = engine,
                    updateSoundPose = { eye, center, avatarPos ->
                        host.soundController.updateCameraPose(eye, center, avatarPos)
                    },
                    updateSessionCameraPose = { eye, center, up ->
                        host.session.updateCameraPose(eye, center, up)
                    },
                )
                val initialHudLayout = host.hudOverlayLayoutSettings.value
                engine.setGlobalHudLayout(
                    globalScale = initialHudLayout.globalScale,
                    paddingH = initialHudLayout.horizontalPadding,
                    paddingTop = initialHudLayout.topPadding,
                    paddingBottom = initialHudLayout.bottomPadding,
                )
                syncCameraRigForCreatedEngine(
                    cameraRig = engine.cameraRig,
                    previousCameraRig = previous?.cameraRig,
                    sessionBodyYawRadians = host.session.bodyYawRadians,
                )
                if (previous != null && previous !== engine) {
                    engine.hudEditLayoutMode = previous.hudEditLayoutMode
                    engine.renderDebugFilter = previous.renderDebugFilter
                }
                engineHolder[0] = engine
            }
        }

        val _ = StagedMaterialPreloader.coordinateRenderAttempt<Pair<WorldRenderEngine, RenderBackendStatus>>(
            shouldTrack = renderEngineBackend == RenderEngineBackend.FILAMENT,
            isActive = isActiveFlow,
            beginAttempt = {
                // Synchronous crash-recovery marker: if native engine creation,
                // optional material staging, SwapChain creation, or the first
                // Filament frame kills the process, next launch either steps
                // Vulkan down to Filament OpenGL ES with a fallback latch or
                // auto-reverts to Lumiya GLES instead of crash-looping on the
                // persisted Filament preference.
                host.beginRenderAttempt(resolvedFilamentApi)
            },
            completeAttempt = { host.completeRenderAttempt() },
            shouldPreloadCore = { needsCorePreload },
            resolveOptionalNames = {
                RenderTierPolicy.forTier(host.deviceTier)
                    .filterOptionalMaterialNames(Materials.OPTIONAL_MATERIAL_NAMES)
            },
            prepareAttempt = {
                if (renderEngineBackend == RenderEngineBackend.FILAMENT) {
                    NativeGraphicsLoader.ensureInitialized(host.bugReporter)
                }
                val (major, minor, capability) = awaitSharedRenderBackendProbe(
                    probeJob = host.renderBackendProbeJob,
                    statusProvider = { host.renderBackendStatus.value },
                )
                glesMajor = major
                glesMinor = minor
                vulkanCapability = capability
                val activeLatch = RenderBackendProbe.resolveVulkanAutoFallbackLatch(
                    prefs = host.prefs,
                    currentAppVersion = RenderBackendProbe.currentAppVersionToken(ctx),
                )
                val preFlight = RenderBackendProbe.evaluatePreFlight(
                    requested = renderEngineBackend,
                    glesMajor = glesMajor,
                    glesMinor = glesMinor,
                    filamentApiPreference = filamentGraphicsApi,
                    vulkanCapability = vulkanCapability,
                    vulkanRuntimeFallbackActive = activeLatch != null,
                    vulkanRuntimeFallbackLatch = activeLatch,
                )
                needsCorePreload = preFlight.activeBackend == RenderEngineBackend.FILAMENT
                preFlightTargetApi = preFlight.activeFilamentApi
                resolvedFilamentApi = if (preFlight.activeBackend == RenderEngineBackend.FILAMENT) {
                    preFlight.activeFilamentApi
                } else {
                    null
                }
                if (resolvedFilamentApi != null && isActiveFlow.value) {
                    host.beginRenderAttempt(resolvedFilamentApi)
                }
            },
            preloadCore = {
                MobileMaterialCompiler.prepareCoreMaterialPayloads(
                    ctx,
                    names = Materials.selectCoreStartupMaterialNames(host.deviceTier),
                    targetApi = preFlightTargetApi,
                )
            },
            createEngine = { corePayloads -> createSelection(renderEngineBackend, corePayloads) },
            requiresFirstFrame = { (engine, _) -> engine is WorldRenderer },
            attachFirstFrameListener = { (engine, _), onRendered ->
                (engine as? WorldRenderer)?.onFirstFrameRendered = {
                    onRendered()
                    onFirstViewportFrameReady()
                }
            },
            onEngineReady = { selection ->
                if (selection.first is WorldRenderer &&
                    selection.second.activeBackend == RenderEngineBackend.FILAMENT &&
                    selection.second.activeFilamentApi != resolvedFilamentApi
                ) {
                    resolvedFilamentApi = selection.second.activeFilamentApi
                    if (isActiveFlow.value) {
                        host.beginRenderAttempt(resolvedFilamentApi)
                    }
                }
                engineSelection = selection
            },
            prepareOptional = { name ->
                val activeTargetApi = (engineHolder[0] as? WorldRenderer)?.activeFilamentApi
                    ?: preFlightTargetApi
                MobileMaterialCompiler.prepareOptionalMaterialPayload(ctx, name, targetApi = activeTargetApi)
            },
            attachOptional = { (engine, _), name, payload ->
                (engine as? WorldRenderer)?.attachOptionalMaterial(name, payload) == true
            },
            warmOptionalVariant = { (engine, _), name ->
                val _ = (engine as? WorldRenderer)?.warmOptionalMaterialVariant(name)
            },
            cancelPendingWarmups = { (engine, _) ->
                (engine as? WorldRenderer)?.cancelPendingMaterialWarmups()
            },
            onOptionalFailure = { name, error ->
                Log.w("WorldScreen", "Optional material '$name' failed to stage; continuing without it", error)
            },
            onInitFailureFallback = if (renderEngineBackend == RenderEngineBackend.FILAMENT) {
                { t ->
                    // Core material preload or engine wiring failed outside the guarded
                    // WorldRenderer constructor. Never crash from a settings tap: fall
                    // back to the Lumiya GLES engine with the standard fallback notice.
                    Log.e("WorldScreen", "Staged renderer init failed; falling back to OpenGL ES", t)
                    val (engine, _) = createSelection(RenderEngineBackend.OPENGL_ES, null)
                    val fallbackSelection = engine to RenderBackendProbe.buildInitFailureFallback(
                        requested = renderEngineBackend,
                        glesMajor = glesMajor,
                        glesMinor = glesMinor,
                        error = t,
                        filamentApiPreference = filamentGraphicsApi,
                        vulkanCapability = vulkanCapability,
                    )
                    engineSelection = fallbackSelection
                    fallbackSelection
                }
            } else {
                null
            },
        )
    }

    DisposableEffect(Unit) {
        onDispose {
            val latest = engineHolder[0]
            if (latest != null && latest !== composedRendererHolder[0]) {
                latest.destroy()
            }
            engineHolder[0] = null
            composedRendererHolder[0] = null
        }
    }

    val selection = engineSelection
    if (selection == null) {
        Box(Modifier.fillMaxSize())
        return
    }
    val renderer: WorldRenderEngine = selection.first
    val initialBackendStatus = selection.second
    composedRendererHolder[0] = renderer
    LaunchedEffect(renderer, initialBackendStatus) {
        host.updateRenderBackendStatus(initialBackendStatus)
        renderer.gpuSkinningSupportedState.collect { supported ->
            if (supported != null) {
                val current = host.renderBackendStatus.value
                if (current.gpuSkinningSupported != supported) {
                    host.updateRenderBackendStatus(current.copy(gpuSkinningSupported = supported))
                }
            }
        }
    }
    WorldScreenActiveContent(
        host = host,
        selection = selection,
        engineHolder = engineHolder,
        composedRendererHolder = composedRendererHolder,
        ctx = ctx,
        focusManager = focusManager,
        hostWindowView = hostWindowView,
        scope = scope,
        isActiveFlow = isActiveFlow,
        audioSettings = audioSettings,
        renderEngineBackend = renderEngineBackend,
        filamentGraphicsApi = filamentGraphicsApi,
        renderBackendStatus = renderBackendStatus,
        isActive = isActive,
        zenMode = zenMode,
        onToggleZen = onToggleZen,
        onFocusChat = onFocusChat,
        onOpenGraphicsSettings = onOpenGraphicsSettings,
        onOpenHudLayoutSettings = onOpenHudLayoutSettings,
        onOpenMoreDestination = onOpenMoreDestination,
        onOpenWorldMap = onOpenWorldMap,
        isSplitCockpitDocked = isSplitCockpitDocked,
        isDesktopFloatersActive = isDesktopFloatersActive,
        desktopFloaterFocused = desktopFloaterFocused,
        desktopModalOverlayOpen = desktopModalOverlayOpen,
        onOpenDockedPane = onOpenDockedPane,
        onOpenDesktopFloater = onOpenDesktopFloater,
        onToggleDesktopFloater = onToggleDesktopFloater,
        viewportFocusReturnNonce = viewportFocusReturnNonce,
        onFirstViewportFrameReady = onFirstViewportFrameReady,
        desktopCameraHudVisible = effectiveDesktopCameraHudVisible,
        hasDesktopTaskbar = hasDesktopTaskbar,
        onToggleDesktopCameraHud = effectiveToggleDesktopCameraHud,
        onDismissDesktopCameraHud = effectiveDismissDesktopCameraHud,
        desktopCameraHudOverlayBridge = desktopCameraHudOverlayBridge,
        desktopDockedToolOverlayBridge = desktopDockedToolOverlayBridge,
        onHud2dEditLayoutModeChanged = onHud2dEditLayoutModeChanged,
        onSuppressWorldFloatingOverlaysChanged = onSuppressWorldFloatingOverlaysChanged,
    )
}

internal fun bindSpatialPoseCallback(
    engine: WorldRenderEngine,
    updateSoundPose: (eye: Vec3, center: Vec3, avatarPos: Vec3) -> Unit,
    updateSessionCameraPose: (eye: Vec3, center: Vec3, up: Vec3) -> Unit,
) {
    engine.onSpatialPoseUpdated = { pose, avatarPos ->
        updateSoundPose(pose.eye, pose.center, avatarPos)
        updateSessionCameraPose(pose.eye, pose.center, pose.up)
    }
}
