package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CenterFocusWeak
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.EventSeat
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PanoramaPhotosphere
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.WavingHand
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.linkpoint.core.diagnostics.DiagnosticPickHit
import app.linkpoint.core.diagnostics.SceneDiagnosticsFormatter
import app.linkpoint.core.diagnostics.SceneDiagnosticsSnapshot
import app.linkpoint.core.diagnostics.SceneObjectDiagnostics
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.PickHit
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.input.WorldAction
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkpointHaptics
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import androidx.compose.material.icons.filled.EmojiPeople
import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.R
import app.linkpoint.viewer.world.CapturedSnapshot
import app.linkpoint.viewer.world.RenderBackendProbe
import app.linkpoint.viewer.world.SnapshotCapture
import app.linkpoint.viewer.world.WorldRenderEngine
import app.linkpoint.viewer.world.WorldSurfaceView
import app.linkpoint.viewer.xr.OpenXrSessionManager
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class ActiveWorldTool { NONE, AREA_SEARCH, PHOTOTOOLS, VOICE_MIXER, RLVA_AUDIT, BUILD_STUDIO, DIAGNOSTICS, GESTURES }

@Composable
fun WorldScreen(
    host: ViewerHost,
    isActive: Boolean = true,
    zenMode: Boolean = false,
    onToggleZen: () -> Unit = {},
    onFocusChat: () -> Unit = {},
    onOpenGraphicsSettings: () -> Unit = {},
) {
    val ctx = LocalContext.current.applicationContext
    val focusManager = LocalFocusManager.current
    val hostWindowView = LocalView.current
    val scope = rememberCoroutineScope()
    val renderEngineBackend by host.renderEngineBackend.collectAsState()
    val renderBackendStatus by host.renderBackendStatus.collectAsState()
    val engineSelection = remember(renderEngineBackend) {
        RenderBackendProbe.createEngineWithFallback(
            requested = renderEngineBackend,
            context = ctx,
            session = host.session,
            meshes = host.meshes,
            textureFetcher = host.textures,
            sculpts = host.sculpts,
            materialFetcher = host.materials,
            animFetcher = host.animations,
            predictivePreloader = host.predictivePreloader,
            sharedResourcePool = host.sharedRenderPool,
        ).also { (engine, _) ->
            engine.onCameraPoseUpdated = host.soundController::updateCameraPose
        }
    }
    val renderer: WorldRenderEngine = engineSelection.first
    val initialBackendStatus = engineSelection.second
    LaunchedEffect(renderer, initialBackendStatus) {
        host.updateRenderBackendStatus(initialBackendStatus)
    }

    var surfaceViewRef by remember { mutableStateOf<WorldSurfaceView?>(null) }
    var composeHudFocused by remember { mutableStateOf(false) }
    var surfaceHasViewFocus by remember { mutableStateOf(true) }
    val worldChatFocusRequester = remember { FocusRequester() }
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    // Synchronize graphics & power-user settings into WorldRenderer.
    val skyIbl by host.dynamicSkyIbl.collectAsState()
    LaunchedEffect(skyIbl) { renderer.dynamicSkyIbl = skyIbl }
    val shadowDetail by host.shadowDetail.collectAsState()
    LaunchedEffect(shadowDetail) { renderer.shadowDetail = shadowDetail }
    val glowOn by host.glowOn.collectAsState()
    LaunchedEffect(glowOn) { renderer.glowOn = glowOn }
    val auroraSettings by host.auroraSettings.collectAsState()
    LaunchedEffect(auroraSettings) { renderer.auroraSettings = auroraSettings }
    val vramBudgetMb by host.vramBudgetMb.collectAsState()
    LaunchedEffect(vramBudgetMb) { renderer.setVramBudgetMb(vramBudgetMb) }
    val maxArc by host.maxAvatarComplexity.collectAsState()
    val avatarOverrides by host.avatarOverrides.collectAsState()
    LaunchedEffect(maxArc, avatarOverrides) { renderer.setAvatarComplexitySettings(maxArc, avatarOverrides) }
    val stereoEnabled by host.stereoPreviewEnabled.collectAsState()
    LaunchedEffect(stereoEnabled) { renderer.stereoPreviewEnabled = stereoEnabled }
    val gpuSkinning by host.gpuSkinningEnabled.collectAsState()
    LaunchedEffect(gpuSkinning) { renderer.gpuSkinningEnabled = gpuSkinning }
    val shadowScale by host.shadowResolutionScale.collectAsState()
    LaunchedEffect(shadowScale) { renderer.shadowResolutionScale = shadowScale }
    val drawDistanceMeters by host.drawDistanceMeters.collectAsState()
    LaunchedEffect(drawDistanceMeters) { renderer.drawDistanceMeters = drawDistanceMeters }
    val maxDrawnObjects by host.maxDrawnObjects.collectAsState()
    LaunchedEffect(maxDrawnObjects) { renderer.maxDrawnObjects = maxDrawnObjects }
    val lodFactor by host.lodFactor.collectAsState()
    LaunchedEffect(lodFactor) { renderer.lodFactor = lodFactor }
    val dynamicResolution by host.dynamicResolutionEnabled.collectAsState()
    LaunchedEffect(dynamicResolution) { renderer.dynamicResolutionEnabled = dynamicResolution }
    val batterySaver by host.batterySaverEnabled.collectAsState()
    LaunchedEffect(batterySaver) { renderer.batterySaverEnabled = batterySaver }
    val vsyncMode by host.vsyncMode.collectAsState()
    LaunchedEffect(vsyncMode) { renderer.vsyncMode = vsyncMode }
    val predictivePreloading by host.predictiveTexturePreloading.collectAsState()
    LaunchedEffect(predictivePreloading) { renderer.predictiveTexturePreloadingEnabled = predictivePreloading }
    val keepWorldInBackground by host.keepWorldSceneInBackground.collectAsState()
    LaunchedEffect(keepWorldInBackground) { renderer.backgroundWarmupEnabled = keepWorldInBackground }
    val developerMode by host.developerModeEnabled.collectAsState()
    val perfMonitorEnabled by host.performanceMonitorEnabled.collectAsState()
    val preloadTelemetry by host.predictivePreloadTelemetry.collectAsState()
    val hideSelfMouselook by host.hideSelfInMouselook.collectAsState()
    val hapticsEnabled by host.hapticFeedbackEnabled.collectAsState()
    LaunchedEffect(hapticsEnabled) { renderer.hapticsEnabled = hapticsEnabled }
    val performHaptic = rememberHapticPerformer()
    val xrIpdMm by host.xrIpdMm.collectAsState()
    LaunchedEffect(xrIpdMm, stereoEnabled) {
        renderer.cameraRig.stereo = renderer.cameraRig.stereo.copy(
            enabled = stereoEnabled,
            ipdMeters = xrIpdMm / 1000f,
        )
    }
    val xrHeadTracking by host.xrHeadTrackingEnabled.collectAsState()
    val xrManager = remember(ctx) { OpenXrSessionManager(ctx) }
    DisposableEffect(xrManager, isActive, stereoEnabled, xrHeadTracking) {
        xrManager.onHeadPose = { q ->
            renderer.cameraRig.stereo = renderer.cameraRig.stereo.copy(headRotation = q)
        }
        if (isActive && stereoEnabled && xrHeadTracking) {
            xrManager.startTracking()
        } else {
            xrManager.stopTracking()
        }
        onDispose {
            xrManager.stopTracking()
            xrManager.onHeadPose = null
        }
    }
    val activeBeacon by host.activeBeacon.collectAsState()
    LaunchedEffect(activeBeacon) { renderer.activeBeacon = activeBeacon }

    val focusTarget by host.focusCameraTarget.collectAsState()
    LaunchedEffect(focusTarget) {
        val target = focusTarget ?: return@LaunchedEffect
        renderer.cameraRig.focusOn(target)
        host.focusCameraTarget.value = null
    }

    val isSeated by host.session.isSeated.collectAsState()
    val quickTouch by host.quickTouchEnabled.collectAsState()
    val rlvaEnabled by host.rlvaEnabled.collectAsState()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsState()
    val pendingTeleportPrompt by host.pendingTeleportPrompt.collectAsState()
    val activeTeleport by host.session.teleportSession.collectAsState()
    val activeError by host.errorRecoveryManager.activeError.collectAsState()
    val axes by host.worldInput.axes.collectAsState()
    val inputConfig by host.worldInput.config.collectAsState()

    var selectedPick by remember { mutableStateOf<PickHit?>(null) }
    var buildStudioTarget by remember { mutableStateOf<Pair<PickHit?, BuildStudioTab>?>(null) }
    var quickTouchBanner by remember { mutableStateOf<Pair<PickHit, String>?>(null) }
    var activeTool by remember { mutableStateOf(ActiveWorldTool.NONE) }
    var camModeLabel by remember { mutableStateOf(renderer.cameraRig.mode.label) }
    var capturingPhoto by remember { mutableStateOf(false) }
    var capturing360 by remember { mutableStateOf(false) }
    var captureStatus by remember { mutableStateOf<String?>(null) }
    var hudMenuOpen by remember { mutableStateOf(false) }
    val localHoverHeight by host.localHoverHeight.collectAsState()
    var showHoverPopover by remember { mutableStateOf(false) }
    LaunchedEffect(zenMode) {
        if (zenMode) showHoverPopover = false
    }

    var diagnosticPickMode by remember { mutableStateOf(false) }
    var diagnosticHits by remember { mutableStateOf<List<DiagnosticPickHit>>(emptyList()) }
    var selectedDiagnosticHitIndex by remember { mutableIntStateOf(0) }
    var inspectedDiagnosticObj by remember { mutableStateOf<SceneObjectDiagnostics?>(null) }
    var diagnosticsSnapshot by remember { mutableStateOf<SceneDiagnosticsSnapshot?>(null) }
    var diagnosticsTab by remember { mutableStateOf(DiagnosticsTab.OBJECTS) }
    var renderFilterState by remember { mutableStateOf(renderer.renderDebugFilter) }

    LaunchedEffect(hideSelfMouselook) {
        renderer.updateRenderDebugFilter { it.copy(hideSelfInMouselook = hideSelfMouselook) }
        renderFilterState = renderer.renderDebugFilter
    }
    LaunchedEffect(diagnosticPickMode) {
        renderer.diagnosticPickMode = diagnosticPickMode
    }
    LaunchedEffect(developerMode) {
        if (!developerMode) {
            diagnosticPickMode = false
            if (activeTool == ActiveWorldTool.DIAGNOSTICS) {
                activeTool = ActiveWorldTool.NONE
            }
        }
    }

    val anyOverlayOpen = selectedPick != null ||
        activeTool != ActiveWorldTool.NONE ||
        hudMenuOpen ||
        showHoverPopover ||
        capturing360 ||
        diagnosticPickMode ||
        pendingTeleportPrompt != null ||
        activeTeleport != null ||
        activeError != null

    val viewportHoldsFocus = !composeHudFocused && surfaceHasViewFocus

    LaunchedEffect(isActive, anyOverlayOpen) {
        host.worldInput.overlayOpen = if (isActive) anyOverlayOpen else false
    }
    LaunchedEffect(isActive, viewportHoldsFocus) {
        host.worldInput.viewportFocused = isActive && viewportHoldsFocus
    }
    LaunchedEffect(isActive) {
        if (!isActive) {
            composeHudFocused = false
        }
    }

    LaunchedEffect(quickTouchBanner) {
        if (quickTouchBanner != null) {
            delay(3200)
            quickTouchBanner = null
        }
    }

    LaunchedEffect(renderer) {
        renderer.onWorldPick = { hit ->
            val targetId = hit.fullId ?: hit.obj.fullId
            if (!hit.isAvatar) {
                host.session.requestObjectProperties(hit.obj.localId, targetId)
            } else if (targetId != null) {
                host.session.requestAgentName(targetId)
            }
            if (!hit.isAvatar && host.quickTouchEnabled.value) {
                LinkpointHaptics.perform(
                    view = surfaceViewRef ?: hostWindowView,
                    effect = HapticEffect.VIEWPORT_QUICK_TOUCH,
                    enabled = host.hapticFeedbackEnabled.value,
                )
                host.session.touchObject(hit.obj.localId, hit.faceIndex, hit.worldPoint, hit.uv, hit.st)
                val props = host.session.objectPropertiesFor(hit.obj.localId, targetId)
                val label = props?.name?.takeIf { it.isNotBlank() }
                    ?: targetId?.let { host.session.knownName(it) }?.takeIf { it.isNotBlank() }
                    ?: "Object #${hit.obj.localId}"
                quickTouchBanner = hit to "Touched $label · Face ${hit.faceIndex}"
            } else {
                LinkpointHaptics.perform(
                    view = surfaceViewRef ?: hostWindowView,
                    effect = HapticEffect.VIEWPORT_PICK,
                    enabled = host.hapticFeedbackEnabled.value,
                )
                quickTouchBanner = null
                selectedPick = hit
                activeTool = ActiveWorldTool.NONE
            }
        }
        renderer.onDiagnosticPick = { hits ->
            LinkpointHaptics.perform(
                view = surfaceViewRef ?: hostWindowView,
                effect = HapticEffect.VIEWPORT_PICK,
                enabled = host.hapticFeedbackEnabled.value,
            )
            diagnosticPickMode = false
            selectedPick = null
            quickTouchBanner = null
            diagnosticHits = hits
            selectedDiagnosticHitIndex = 0
            inspectedDiagnosticObj = hits.firstOrNull()?.obj
            diagnosticsTab = DiagnosticsTab.INSPECT
            diagnosticsSnapshot = renderer.captureSceneDiagnostics(includeMeshIntegrityCheck = true)
            activeTool = ActiveWorldTool.DIAGNOSTICS
            scope.launch {
                surfaceViewRef?.let { SnapshotCapture.captureBugReportSnapshot(it)?.let(host::updateCachedViewportSnapshot) }
            }
            for (hit in hits.take(6)) {
                val uuid = hit.obj.fullId?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                if (uuid != null && (hit.obj.category == app.linkpoint.core.diagnostics.SceneObjectCategory.SELF_AVATAR ||
                        hit.obj.category == app.linkpoint.core.diagnostics.SceneObjectCategory.OTHER_AVATAR)
                ) {
                    host.session.requestAgentName(uuid)
                } else {
                    host.session.requestObjectProperties(hit.obj.localId, uuid)
                }
            }
        }
    }

    val latestIsActive by rememberUpdatedState(isActive)
    DisposableEffect(renderer, host) {
        host.activeWorldCaptureHook = { includeScene, includeSnapshot, resolveMissingNames ->
            var sceneMd = ""
            var objCount = 0
            var drawnCount = 0
            if (includeScene) {
                val initial = renderer.captureSceneDiagnostics(
                    includeMeshIntegrityCheck = true,
                    includeAllRegionObjects = true,
                )
                val finalSnap = if (resolveMissingNames && initial.missingNameRequests.isNotEmpty()) {
                    host.resolveNamesForObjects(initial.missingNameRequests, maxRequests = 500, timeoutMs = 1500L)
                    renderer.captureSceneDiagnostics(
                        includeMeshIntegrityCheck = true,
                        includeAllRegionObjects = true,
                    )
                } else {
                    initial
                }
                sceneMd = SceneDiagnosticsFormatter.toFullSceneMarkdown(finalSnap)
                objCount = finalSnap.regionObjectCount
                drawnCount = finalSnap.drawnCount
            }
            val capturedSnap: CapturedSnapshot? = if (includeSnapshot && latestIsActive) {
                surfaceViewRef?.takeIf { it.isShown }?.let { SnapshotCapture.captureBugReportSnapshot(it) }
            } else {
                null
            }
            ViewerHost.CapturedWorldSceneBundle(
                sceneReportMarkdown = sceneMd,
                sceneObjectCount = objCount,
                sceneDrawnCount = drawnCount,
                snapshot = capturedSnap,
            )
        }
        onDispose {
            host.activeWorldCaptureHook = null
        }
    }

    // Back button closes diagnostic pick mode, hover popover, HUD menu, pick sheet, or floating tool drawer first.
    BackHandler(enabled = isActive && (diagnosticPickMode || showHoverPopover || selectedPick != null || activeTool != ActiveWorldTool.NONE || hudMenuOpen)) {
        when {
            diagnosticPickMode -> diagnosticPickMode = false
            showHoverPopover -> showHoverPopover = false
            hudMenuOpen -> hudMenuOpen = false
            selectedPick != null -> selectedPick = null
            else -> activeTool = ActiveWorldTool.NONE
        }
    }

    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, isActive, renderer, keepWorldInBackground, batterySaver) {
        fun syncActiveState(resumed: Boolean) {
            val shouldRenderVisible = isActive && resumed
            val shouldWarmInBackground = !isActive && resumed && keepWorldInBackground && !batterySaver
            host.worldInput.worldActive = shouldRenderVisible
            if (shouldRenderVisible) {
                host.worldInput.viewportFocused = viewportHoldsFocus
                renderer.start()
            } else {
                host.worldInput.clearHeld()
                host.session.setMovement(0, 0)
                diagnosticPickMode = false
                renderer.diagnosticPickMode = false
                if (shouldWarmInBackground) {
                    // Keep Choreographer ticking while SurfaceView is GONE so the 1x1 headless
                    // SwapChain / EGL pbuffer warms pending uploads at ~2 Hz.
                    renderer.start()
                } else {
                    renderer.stop()
                }
            }
        }
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) syncActiveState(resumed = true)
            if (e == Lifecycle.Event.ON_PAUSE) syncActiveState(resumed = false)
        }
        owner.lifecycle.addObserver(obs)
        syncActiveState(resumed = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
        onDispose {
            owner.lifecycle.removeObserver(obs)
            host.worldInput.worldActive = false
            host.worldInput.clearHeld()
            host.session.setMovement(0, 0)
            renderer.stop()
        }
    }

    // Destroy Filament engine & GPU caches only when WorldScreen truly leaves composition (logout / option off).
    DisposableEffect(renderer) {
        onDispose {
            host.worldInput.worldActive = false
            host.worldInput.overlayOpen = false
            host.worldInput.viewportFocused = true
            host.worldInput.clearHeld()
            host.session.setMovement(0, 0)
            renderer.diagnosticPickMode = false
            renderer.onDiagnosticPick = null
            renderer.onWorldPick = null
            renderer.destroy()
        }
    }

    var fly by remember { mutableStateOf(false) }
    var stats by remember { mutableStateOf(renderer.stats) }
    var wornHuds by remember { mutableStateOf(renderer.wornHuds) }
    var displayedHud by remember { mutableStateOf(renderer.displayedHudId) }

    // Accessible single-pointer press-and-hold + onClick step nudge state (zero drag slop required).
    val fwdInteraction = remember { MutableInteractionSource() }
    val backInteraction = remember { MutableInteractionSource() }
    val leftInteraction = remember { MutableInteractionSource() }
    val rightInteraction = remember { MutableInteractionSource() }
    val upInteraction = remember { MutableInteractionSource() }
    val downInteraction = remember { MutableInteractionSource() }
    val zoomInInteraction = remember { MutableInteractionSource() }
    val zoomOutInteraction = remember { MutableInteractionSource() }

    val fwdPressed by fwdInteraction.collectIsPressedAsState()
    val backPressed by backInteraction.collectIsPressedAsState()
    val leftPressed by leftInteraction.collectIsPressedAsState()
    val rightPressed by rightInteraction.collectIsPressedAsState()
    val upPressed by upInteraction.collectIsPressedAsState()
    val downPressed by downInteraction.collectIsPressedAsState()
    val zoomInPressed by zoomInInteraction.collectIsPressedAsState()
    val zoomOutPressed by zoomOutInteraction.collectIsPressedAsState()

    LaunchedEffect(upPressed) { if (upPressed) performHaptic(HapticEffect.MOVEMENT_PRESS) }
    LaunchedEffect(downPressed) { if (downPressed) performHaptic(HapticEffect.MOVEMENT_PRESS) }
    LaunchedEffect(zoomInPressed) { if (zoomInPressed) performHaptic(HapticEffect.MOVEMENT_PRESS) }
    LaunchedEffect(zoomOutPressed) { if (zoomOutPressed) performHaptic(HapticEffect.MOVEMENT_PRESS) }

    var stepFwd by remember { mutableIntStateOf(0) }
    var stepTurn by remember { mutableIntStateOf(0) }
    var stepUp by remember { mutableIntStateOf(0) }
    var fwdStepJob by remember { mutableStateOf<Job?>(null) }
    var turnStepJob by remember { mutableStateOf<Job?>(null) }
    var upStepJob by remember { mutableStateOf<Job?>(null) }

    fun pulseForwardStep(dir: Int) {
        fwdStepJob?.cancel()
        stepFwd = dir
        fwdStepJob = scope.launch {
            delay(STEP_NUDGE_MS)
            stepFwd = 0
        }
    }

    fun pulseTurnStep(dir: Int) {
        renderer.cameraRig.orbit(deltaYaw = dir * STEP_TURN_RAD, deltaPitch = 0f)
        turnStepJob?.cancel()
        stepTurn = dir
        turnStepJob = scope.launch {
            delay(STEP_NUDGE_MS)
            stepTurn = 0
        }
    }

    fun pulseVerticalStep(dir: Int) {
        upStepJob?.cancel()
        stepUp = dir
        upStepJob = scope.launch {
            delay(STEP_NUDGE_MS)
            stepUp = 0
        }
    }

    // Discrete one-shot hardware keyboard & gamepad actions (Standard SL defaults, editable in Settings).
    LaunchedEffect(host.worldInput, isActive) {
        if (!isActive) return@LaunchedEffect
        host.worldInput.actions.collect { action ->
            when (action) {
                WorldAction.TOGGLE_FLY -> {
                    fly = !fly
                    if (!fly) {
                        upStepJob?.cancel()
                        stepUp = 0
                    }
                }
                WorldAction.TOGGLE_RUN -> {
                    host.session.setAlwaysRun(!host.session.alwaysRun.value)
                }
                WorldAction.TOGGLE_MOUSELOOK -> {
                    renderer.cameraRig.toggleMouselook()
                    camModeLabel = renderer.cameraRig.mode.label
                }
                WorldAction.RESET_CAMERA -> {
                    renderer.cameraRig.resetToDefault()
                    camModeLabel = renderer.cameraRig.mode.label
                }
                WorldAction.INTERACT_RETICLE -> {
                    renderer.pickCenter()?.let { hit ->
                        val targetId = hit.fullId ?: hit.obj.fullId
                        if (!hit.isAvatar) host.session.requestObjectProperties(hit.obj.localId, targetId)
                        selectedPick = hit
                        activeTool = ActiveWorldTool.NONE
                    }
                }
                WorldAction.SIT_OR_STAND -> {
                    if (host.session.isSeated.value) {
                        host.session.standUp()
                    } else {
                        val hit = renderer.pickCenter()
                        hit?.fullId?.let { id -> if (!hit.isAvatar) host.session.sitOn(id) }
                    }
                }
                WorldAction.TOGGLE_VOICE_MUTE -> {
                    host.session.voice.setMicrophoneMuted(!host.session.voice.microphoneMuted)
                }
                WorldAction.FOCUS_CHAT -> {
                    if (!zenMode && selectedPick == null) {
                        runCatching { worldChatFocusRequester.requestFocus() }
                            .onFailure { onFocusChat() }
                    } else {
                        onFocusChat()
                    }
                }
                WorldAction.TOGGLE_ZEN_HUD -> onToggleZen()
                WorldAction.OPEN_QUICK_MENU -> {
                    activeTool = if (activeTool == ActiveWorldTool.AREA_SEARCH) ActiveWorldTool.NONE else ActiveWorldTool.AREA_SEARCH
                }
                else -> Unit
            }
        }
    }

    // Smooth ~60 Hz (or 30 Hz when power/adaptive capped) look/turn/zoom + 10 Hz simulator AgentUpdate movement dispatch.
    LaunchedEffect(isActive) {
        if (!isActive) {
            fwdStepJob?.cancel()
            turnStepJob?.cancel()
            upStepJob?.cancel()
            stepFwd = 0
            stepTurn = 0
            stepUp = 0
            host.worldInput.clearHeld()
            host.session.setMovement(0, 0)
            return@LaunchedEffect
        }
        var accumMs = 0L
        while (true) {
            val stepMs = if (host.batterySaverEnabled.value || renderer.stats.targetFps <= 35) 33L else 16L
            val dt = stepMs / 1000f
            val curAxes = host.worldInput.axes.value
            val cfg = host.worldInput.config.value

            val uiTurn = when {
                leftPressed && !rightPressed -> 1
                rightPressed && !leftPressed -> -1
                else -> 0
            }
            val uiZoom = when {
                zoomInPressed && !zoomOutPressed -> 1f
                zoomOutPressed && !zoomInPressed -> -1f
                else -> 0f
            }

            // Continuous camera orbit / mouselook / zoom from keyboard chords, analog sticks, or held UI buttons.
            if (abs(curAxes.lookYaw) > 0.01f || abs(curAxes.lookPitch) > 0.01f) {
                renderer.cameraRig.orbit(
                    deltaYaw = -curAxes.lookYaw * 2.2f * dt,
                    deltaPitch = curAxes.lookPitch * 1.8f * dt,
                )
            }
            val activeTurnRate = when {
                abs(curAxes.turnYaw) > 0.01f -> curAxes.turnYaw
                uiTurn != 0 -> uiTurn.toFloat()
                else -> 0f
            }
            if (abs(activeTurnRate) > 0.01f) {
                renderer.cameraRig.orbit(deltaYaw = activeTurnRate * cfg.turnSpeedRadPerSec * dt, deltaPitch = 0f)
            }
            val activeZoomRate = if (abs(curAxes.zoomDelta) > 0.01f) curAxes.zoomDelta else uiZoom
            if (abs(activeZoomRate) > 0.01f) {
                renderer.cameraRig.zoom(-activeZoomRate * 12f * dt)
            }

            accumMs += stepMs
            if (accumMs >= 96L) {
                accumMs = 0L
                val touchFwd = when {
                    fwdPressed && !backPressed -> 1
                    backPressed && !fwdPressed -> -1
                    else -> stepFwd
                }
                val touchTurn = if (uiTurn != 0) uiTurn else stepTurn
                val touchUp = if (fly) {
                    when {
                        upPressed && !downPressed -> 1
                        downPressed && !upPressed -> -1
                        else -> stepUp
                    }
                } else {
                    0
                }

                val hwFwd = if (curAxes.moveForward > 0.2f) 1 else if (curAxes.moveForward < -0.2f) -1 else 0
                val hwStrafe = if (curAxes.moveStrafe > 0.2f) 1 else if (curAxes.moveStrafe < -0.2f) -1 else 0
                val hwUp = if (curAxes.moveUp > 0.2f) 1 else if (curAxes.moveUp < -0.2f) -1 else 0
                val hwTurn = if (curAxes.turnYaw > 0.2f) 1 else if (curAxes.turnYaw < -0.2f) -1 else 0

                val fwd = if (hwFwd != 0) hwFwd else touchFwd
                val vertical = if (hwUp != 0) hwUp else touchUp
                val turn = if (hwTurn != 0) hwTurn else touchTurn

                host.session.setMovement(
                    forward = fwd,
                    strafe = hwStrafe,
                    up = vertical,
                    yaw = renderer.yaw,
                    fly = fly,
                    turn = turn,
                    mouselook = renderer.cameraRig.mode == CameraMode.MOUSELOOK,
                )
                stats = renderer.stats
                wornHuds = renderer.wornHuds
                displayedHud = renderer.displayedHudId
                camModeLabel = renderer.cameraRig.mode.label
            }
            delay(stepMs)
        }
    }

    fun trigger2dSnapshot() {
        val sv = surfaceViewRef ?: return
        capturingPhoto = true
        captureStatus = "Capturing 2D snapshot…"
        scope.launch {
            val captured = SnapshotCapture.captureBugReportSnapshot(sv)
            if (captured != null) {
                host.updateCachedViewportSnapshot(captured)
            }
            val saved = if (captured != null) {
                SnapshotCapture.saveJpegBytesToPictures(ctx, captured.jpegBytes)
            } else {
                SnapshotCapture.save2dSnapshot(ctx, sv)
            }
            performHaptic(if (saved != null) HapticEffect.CONFIRM else HapticEffect.REJECT)
            captureStatus = if (saved != null) "Saved $saved to Pictures/Linkpoint" else "Snapshot failed"
            capturingPhoto = false
        }
    }

    fun trigger360Panorama() {
        val sv = surfaceViewRef ?: return
        capturingPhoto = true
        capturing360 = true
        captureStatus = "Capturing 360° panorama…"
        scope.launch {
            try {
                // Allow the static scrim to compose before flipping the 6 cubemap camera directions (WCAG 2.3.1).
                delay(32)
                val origin = renderer.currentEyePosition()
                val poses = renderer.cameraRig.cubemapPoses(origin)
                val captured = ArrayList<Bitmap>(6)
                for (pose in poses) {
                    renderer.cubemapPoseOverride = pose
                    delay(80) // allow Filament to draw 2+ clean frames at this face pose
                    val bmp = SnapshotCapture.captureSurfaceBitmap(sv, targetWidth = 512, targetHeight = 512)
                        ?: break
                    captured += bmp
                }
                renderer.cubemapPoseOverride = null
                if (captured.size == 6) {
                    captureStatus = "Stitching 360° equirectangular JPEG…"
                    val saved = SnapshotCapture.stitchAndSave360Panorama(ctx, captured.toTypedArray())
                    performHaptic(if (saved != null) HapticEffect.CONFIRM else HapticEffect.REJECT)
                    captureStatus = if (saved != null) "Saved 360° $saved" else "360° stitch failed"
                } else {
                    captured.forEach { it.recycle() }
                    performHaptic(HapticEffect.REJECT)
                    captureStatus = "360° capture interrupted"
                }
            } finally {
                renderer.cubemapPoseOverride = null
                capturing360 = false
                capturingPhoto = false
            }
        }
    }

    val cs = MaterialTheme.colorScheme
    val layout = LocalLinkpointLayout.current
    val hudInsetModifier = if (zenMode) Modifier.systemBarsPadding() else Modifier

    Box(Modifier.fillMaxSize()) {
        AndroidView(
            factory = { c ->
                WorldSurfaceView(c).also { sv ->
                    sv.visibility = if (isActive) View.VISIBLE else View.GONE
                    surfaceViewRef = sv
                    sv.onViewportFocusChanged = { gained ->
                        if (gained) {
                            surfaceHasViewFocus = true
                        }
                    }
                    sv.onWindowFocusStateChanged = { newFocus ->
                        surfaceHasViewFocus = newFocus == null || newFocus === sv
                    }
                    sv.onViewportTouchDown = {
                        focusManager.clearFocus()
                        composeHudFocused = false
                        surfaceHasViewFocus = true
                    }
                    renderer.attach(sv)
                }
            },
            update = { sv ->
                val desiredVisibility = if (isActive) View.VISIBLE else View.GONE
                if (sv.visibility != desiredVisibility) {
                    sv.visibility = desiredVisibility
                }
                if (isActive) {
                    val currentFocus = hostWindowView.findFocus()
                    if (currentFocus == null || currentFocus === sv) {
                        surfaceHasViewFocus = true
                    }
                }
            },
            modifier = Modifier
                .fillMaxSize()
                .testTag("world_surface_view"),
        )

        if (isActive) {
            // Subtle center reticle crosshair in Mouselook or when using a game controller.
            if (!capturing360 && (renderer.cameraRig.mode == CameraMode.MOUSELOOK || axes.hardwareActive)) {
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(16.dp)
                        .border(1.5.dp, cs.primary.copy(alpha = 0.78f), CircleShape),
                )
            }

            Box(
                Modifier
                    .fillMaxSize()
                    .then(hudInsetModifier)
                    .onFocusChanged { focusState ->
                        composeHudFocused = focusState.hasFocus
                        if (!focusState.hasFocus) {
                            val wf = hostWindowView.findFocus()
                            surfaceHasViewFocus = wf == null || wf === surfaceViewRef
                        }
                    },
            ) {
            if (!zenMode) {
                Column(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(start = 8.dp, top = 8.dp, end = 64.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (perfMonitorEnabled) {
                        WorldPerformanceMonitorOverlay(
                            stats = stats,
                            vramBudgetMb = vramBudgetMb,
                            preloadTelemetry = preloadTelemetry,
                            diagnosticHudEnabled = developerMode,
                            onDisableOverlay = { host.setPerformanceMonitorEnabled(false) },
                        )
                    } else {
                        // Compact telemetry strip
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = cs.surface.copy(alpha = 0.78f),
                            contentColor = cs.onSurface,
                            border = if (layout.borderWidth > 0.dp) BorderStroke(layout.borderWidth, cs.outlineVariant.copy(alpha = 0.75f)) else null,
                        ) {
                            Column(Modifier.padding(horizontal = 8.dp, vertical = 5.dp)) {
                                val cullSuffix = if (stats.culled > 0) " (${stats.culled} culled)" else ""
                                val syncSuffix = when {
                                    stats.batterySaverActive -> " · Eco ${stats.maxRenderScalePercent}%"
                                    stats.vsyncStatus.isNotBlank() -> " · ${stats.vsyncStatus}"
                                    else -> ""
                                }
                                Text(
                                    "[${stats.engineLabel}] ${stats.drawn}/${stats.objectsInRegion} objs$cullSuffix · ${stats.fps} fps$syncSuffix · ${stats.vramUsedMb}MB",
                                    style = MaterialTheme.typography.labelSmall,
                                )
                                val jellySuffix = if (stats.jellyDolls > 0) " · ${stats.jellyDolls} JellyDolls" else ""
                                val attachSuffix = if (stats.attachments > 0) " · ${stats.attachments} att" else ""
                                val gpuSuffix = if (stats.gpuSkinned > 0) " · ${stats.gpuSkinned} GPU-skin" else ""
                                val shadowSuffix = if (stats.sunShadowsActive) " · CSM" else ""
                                Text(
                                    "${stats.avatars} avatars$attachSuffix$gpuSuffix$jellySuffix · ${stats.particles} ptcl$shadowSuffix",
                                    style = MaterialTheme.typography.labelSmall,
                                )
                                if (stats.meshesPending > 0 || stats.texturesPending > 0) {
                                    Text(
                                        "loading: ${stats.meshesPending} meshes, ${stats.texturesPending} textures",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = cs.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }

                    // Automatic Filament -> OpenGL ES fallback notice banner (dismissible)
                    AnimatedVisibility(
                        visible = renderBackendStatus.showFallbackBanner,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically(),
                    ) {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = cs.tertiaryContainer.copy(alpha = 0.94f),
                            contentColor = cs.onTertiaryContainer,
                            border = BorderStroke(1.dp, cs.tertiary.copy(alpha = 0.55f)),
                            modifier = Modifier
                                .widthIn(max = 460.dp)
                                .semantics { liveRegion = LiveRegionMode.Polite }
                                .testTag("render_fallback_banner"),
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Info,
                                    contentDescription = null,
                                    tint = cs.onTertiaryContainer,
                                    modifier = Modifier.size(18.dp),
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.render_fallback_title),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        text = renderBackendStatus.fallbackReason
                                            ?: "Running on OpenGL ES (${renderBackendStatus.detectedGlesLabel}).",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                                TextButton(
                                    onClick = {
                                        host.dismissRenderFallbackNotice()
                                        onOpenGraphicsSettings()
                                    },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("render_fallback_settings_button"),
                                ) {
                                    Text(
                                        text = stringResource(R.string.render_fallback_settings_action),
                                        color = cs.onTertiaryContainer,
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                }
                                IconButton(
                                    onClick = { host.dismissRenderFallbackNotice() },
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("render_fallback_dismiss_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = stringResource(R.string.render_fallback_dismiss_cd),
                                        tint = cs.onTertiaryContainer,
                                    )
                                }
                            }
                        }
                    }

                    // Polite live-region announcement banner for 2D / 360° snapshot progress & completion
                    val activeStatus = captureStatus
                    if (!activeStatus.isNullOrBlank()) {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = cs.secondaryContainer.copy(alpha = 0.92f),
                            contentColor = cs.onSecondaryContainer,
                            modifier = Modifier
                                .semantics { liveRegion = LiveRegionMode.Polite }
                                .testTag("world_capture_status"),
                        ) {
                            Text(
                                text = activeStatus,
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }

                    // Theme-adapted HUD cockpit toolbar (LCARS pills / Metro tiles / Terminal wireframes / Glass)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        VoiceCockpitPill(
                            host = host,
                            onOpenControls = {
                                selectedPick = null
                                activeTool = if (activeTool == ActiveWorldTool.VOICE_MIXER) ActiveWorldTool.NONE else ActiveWorldTool.VOICE_MIXER
                            },
                        )
                        if (stereoEnabled) {
                            ThemedHudChip(
                                label = "Recenter XR",
                                active = true,
                                accent = cs.tertiary,
                                onClick = { xrManager.recenter() },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("world_xr_recenter_chip"),
                            )
                            ThemedHudChip(
                                label = "Exit Stereo",
                                active = false,
                                onClick = { host.setStereoPreviewEnabled(false) },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("world_xr_exit_chip"),
                            )
                        }
                        ThemedHudChip(
                            label = camModeLabel,
                            icon = Icons.Filled.Videocam,
                            active = renderer.cameraRig.mode != CameraMode.ORBIT,
                            onClick = {
                                renderer.cameraRig.cycleMode()
                                camModeLabel = renderer.cameraRig.mode.label
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("world_camera_mode_chip"),
                        )
                        ThemedHudChip(
                            label = "Search",
                            icon = Icons.Filled.Search,
                            active = activeTool == ActiveWorldTool.AREA_SEARCH,
                            onClick = {
                                selectedPick = null
                                activeTool = if (activeTool == ActiveWorldTool.AREA_SEARCH) ActiveWorldTool.NONE else ActiveWorldTool.AREA_SEARCH
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("world_area_search_chip"),
                        )
                        ThemedHudChip(
                            label = "Photo",
                            icon = Icons.Filled.CameraAlt,
                            active = activeTool == ActiveWorldTool.PHOTOTOOLS,
                            accent = cs.secondary,
                            onClick = {
                                selectedPick = null
                                activeTool = if (activeTool == ActiveWorldTool.PHOTOTOOLS) ActiveWorldTool.NONE else ActiveWorldTool.PHOTOTOOLS
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("world_phototools_chip"),
                        )
                        ThemedHudChip(
                            label = "Gestures",
                            icon = Icons.Filled.WavingHand,
                            active = activeTool == ActiveWorldTool.GESTURES,
                            accent = cs.secondary,
                            onClick = {
                                selectedPick = null
                                activeTool = if (activeTool == ActiveWorldTool.GESTURES) ActiveWorldTool.NONE else ActiveWorldTool.GESTURES
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("world_gestures_chip"),
                        )
                        ThemedHudChip(
                            label = if (quickTouch) "Quick-Touch" else "Sheet Tap",
                            icon = Icons.Filled.Bolt,
                            active = quickTouch,
                            accent = cs.tertiary,
                            onClick = { host.setQuickTouchEnabled(!quickTouch) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("world_quick_touch_chip"),
                        )
                        if (isSeated) {
                            ThemedHudChip(
                                label = "Stand",
                                icon = Icons.Filled.EventSeat,
                                active = true,
                                accent = cs.tertiary,
                                onClick = { host.session.standUp() },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("world_stand_up_chip"),
                            )
                        }
                        if (activeBeacon != null) {
                            ThemedHudChip(
                                label = "Beacon",
                                icon = Icons.Filled.Clear,
                                active = true,
                                accent = cs.tertiary,
                                onClick = { host.setActiveBeacon(null) },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("world_clear_beacon_chip"),
                            )
                        }
                        if (rlvaEnabled) {
                            ThemedHudChip(
                                label = if (rlvaRestrictions.isEmpty()) "RLVa" else "RLVa (${rlvaRestrictions.size})",
                                icon = Icons.Filled.Shield,
                                active = rlvaRestrictions.isNotEmpty(),
                                accent = cs.tertiary,
                                onClick = {
                                    selectedPick = null
                                    activeTool = if (activeTool == ActiveWorldTool.RLVA_AUDIT) ActiveWorldTool.NONE else ActiveWorldTool.RLVA_AUDIT
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("world_rlva_badge"),
                            )
                        }
                        ThemedHudChip(
                            label = "Gestures",
                            icon = Icons.Filled.EmojiPeople,
                            active = activeTool == ActiveWorldTool.GESTURES,
                            accent = cs.secondary,
                            onClick = {
                                selectedPick = null
                                activeTool = if (activeTool == ActiveWorldTool.GESTURES) ActiveWorldTool.NONE else ActiveWorldTool.GESTURES
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("world_gestures_chip"),
                        )
                    }
                }
            }

            // 1-tap Zen 3D toggle (design §7) + Developer Mode Inspect 3D button
            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalIconButton(
                    onClick = {
                        LinkpointHaptics.performToggle(hostWindowView, !zenMode, hapticsEnabled)
                        onToggleZen()
                    },
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = cs.surface.copy(alpha = 0.78f),
                        contentColor = cs.onSurface,
                    ),
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("world_zen_toggle"),
                ) {
                    Icon(
                        imageVector = if (zenMode) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
                        contentDescription = if (zenMode) "Exit Zen 3D mode" else "Enter Zen 3D mode",
                    )
                }

                if (developerMode && !zenMode && !diagnosticPickMode) {
                    ThemedHudChip(
                        label = "Inspect 3D",
                        icon = Icons.Filled.BugReport,
                        active = activeTool == ActiveWorldTool.DIAGNOSTICS || renderFilterState.hasActiveOverrides,
                        accent = cs.tertiary,
                        onClick = {
                            selectedPick = null
                            if (activeTool == ActiveWorldTool.DIAGNOSTICS) {
                                activeTool = ActiveWorldTool.NONE
                            } else {
                                diagnosticsSnapshot = renderer.captureSceneDiagnostics(includeMeshIntegrityCheck = true)
                                renderFilterState = renderer.renderDebugFilter
                                activeTool = ActiveWorldTool.DIAGNOSTICS
                                scope.launch {
                                    surfaceViewRef?.let { SnapshotCapture.captureBugReportSnapshot(it)?.let(host::updateCachedViewportSnapshot) }
                                }
                            }
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("world_inspect_3d_button"),
                    )
                }
            }

            if (diagnosticPickMode) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = cs.tertiaryContainer.copy(alpha = 0.95f),
                    contentColor = cs.onTertiaryContainer,
                    border = BorderStroke(1.5.dp, cs.tertiary),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 12.dp, start = 16.dp, end = 64.dp)
                        .linkpointPoliteStatus("Tap any 3D object or attachment to inspect")
                        .testTag("world_diagnostic_pick_banner"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Filled.TouchApp, contentDescription = null)
                        Text(
                            text = "Tap any 3D object or attachment to inspect",
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        TextButton(
                            onClick = { diagnosticPickMode = false },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("world_diagnostic_pick_cancel"),
                        ) {
                            Text("Cancel")
                        }
                    }
                }
            }

            val pick = selectedPick
            val banner = quickTouchBanner
            val chatBarVisible = pick == null
            val hudBottomClearance = if (chatBarVisible) 70.dp else 16.dp

            // Accessible >= 48dp single-pointer D-pad (hidden while IME is open so 3D view stays clean above chat bar)
            if (!imeVisible) {
                val padAlpha = if (axes.hardwareActive && (inputConfig.keyboardEnabled || inputConfig.gamepadEnabled)) 0.45f else 1f
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = hudBottomClearance)
                        .alpha(padAlpha)
                        .testTag("world_dpad"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    DirectionalPadButton(
                        icon = Icons.Filled.KeyboardArrowUp,
                        label = "Forward",
                        interactionSource = fwdInteraction,
                        onStepClick = { pulseForwardStep(1) },
                        testTag = "world_move_forward",
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        DirectionalPadButton(
                            icon = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                            label = "Turn Left",
                            interactionSource = leftInteraction,
                            onStepClick = { pulseTurnStep(1) },
                            testTag = "world_turn_left",
                        )
                        Spacer(Modifier.size(48.dp))
                        DirectionalPadButton(
                            icon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            label = "Turn Right",
                            interactionSource = rightInteraction,
                            onStepClick = { pulseTurnStep(-1) },
                            testTag = "world_turn_right",
                        )
                    }
                    DirectionalPadButton(
                        icon = Icons.Filled.KeyboardArrowDown,
                        label = "Back",
                        interactionSource = backInteraction,
                        onStepClick = { pulseForwardStep(-1) },
                        testTag = "world_move_back",
                    )
                }

                // Bottom-end single-pointer zoom, HUD scale, flight Up/Down, and Fly/HUD toggles
                Column(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = hudBottomClearance),
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                if (displayedHud != null) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilledTonalIconButton(
                            onClick = { renderer.adjustHudScale(-HUD_SCALE_STEP) },
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = cs.surface.copy(alpha = 0.82f),
                                contentColor = cs.onSurface,
                            ),
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("world_hud_scale_down"),
                        ) {
                            Icon(Icons.Filled.Remove, contentDescription = "Decrease HUD scale")
                        }
                        FilledTonalIconButton(
                            onClick = { renderer.adjustHudScale(HUD_SCALE_STEP) },
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = cs.surface.copy(alpha = 0.82f),
                                contentColor = cs.onSurface,
                            ),
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("world_hud_scale_up"),
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = "Increase HUD scale")
                        }
                        FilledTonalIconButton(
                            onClick = { renderer.resetHudLayout() },
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = cs.surface.copy(alpha = 0.82f),
                                contentColor = cs.onSurface,
                            ),
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("world_hud_reset_layout"),
                        ) {
                            Icon(Icons.Filled.CenterFocusWeak, contentDescription = "Reset HUD scale and position")
                        }
                    }
                }

                // Single-pointer camera zoom (+/-) so two-finger pinch is never required
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilledTonalIconButton(
                        onClick = {
                            renderer.cameraRig.zoom(CAMERA_ZOOM_STEP_METERS)
                            camModeLabel = renderer.cameraRig.mode.label
                        },
                        interactionSource = zoomOutInteraction,
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = cs.surface.copy(alpha = 0.82f),
                            contentColor = cs.onSurface,
                        ),
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("world_zoom_out"),
                    ) {
                        Icon(Icons.Filled.ZoomOut, contentDescription = "Zoom out")
                    }
                    FilledTonalIconButton(
                        onClick = {
                            renderer.cameraRig.zoom(-CAMERA_ZOOM_STEP_METERS)
                            camModeLabel = renderer.cameraRig.mode.label
                        },
                        interactionSource = zoomInInteraction,
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = cs.surface.copy(alpha = 0.82f),
                            contentColor = cs.onSurface,
                        ),
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("world_zoom_in"),
                    ) {
                        Icon(Icons.Filled.ZoomIn, contentDescription = "Zoom in")
                    }
                }

                if (fly) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilledTonalButton(
                            onClick = { pulseVerticalStep(1) },
                            interactionSource = upInteraction,
                            shape = MaterialTheme.shapes.small,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .semantics { contentDescription = "Up" }
                                .testTag("world_fly_up"),
                        ) { Text("Up") }
                        FilledTonalButton(
                            onClick = { pulseVerticalStep(-1) },
                            interactionSource = downInteraction,
                            shape = MaterialTheme.shapes.small,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .semantics { contentDescription = "Down" }
                                .testTag("world_fly_down"),
                        ) { Text("Down") }
                    }
                }

                if (showHoverPopover) {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = cs.surface.copy(alpha = 0.94f),
                        contentColor = cs.onSurface,
                        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.8f)),
                        modifier = Modifier
                            .widthIn(min = 240.dp, max = 300.dp)
                            .testTag("world_hover_popover"),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "${stringResource(R.string.hover_height_panel_title)} · ${String.format(Locale.US, "%+.2f m", localHoverHeight)}",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(
                                    onClick = { showHoverPopover = false },
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("world_hover_close"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = stringResource(R.string.hover_height_close_cd),
                                    )
                                }
                            }
                            Slider(
                                value = localHoverHeight,
                                onValueChange = { next ->
                                    val prevZero = abs(localHoverHeight) < 0.005f
                                    val snapped = if (abs(next) < 0.015f) 0f else next
                                    if (!prevZero && snapped == 0f) {
                                        performHaptic(HapticEffect.SLIDER_STEP)
                                    }
                                    host.setLocalHoverHeight(snapped)
                                },
                                valueRange = -0.5f..0.5f,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("world_hover_slider"),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                FilledTonalIconButton(
                                    onClick = {
                                        performHaptic(HapticEffect.SLIDER_STEP)
                                        host.setLocalHoverHeight(localHoverHeight - 0.01f, syncImmediately = true)
                                    },
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("world_hover_minus"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Remove,
                                        contentDescription = stringResource(R.string.hover_height_decrease_cd),
                                    )
                                }
                                TextButton(
                                    onClick = {
                                        performHaptic(HapticEffect.CONFIRM)
                                        host.setLocalHoverHeight(0f, syncImmediately = true)
                                    },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("world_hover_reset"),
                                ) {
                                    Text(stringResource(R.string.hover_height_reset))
                                }
                                FilledTonalIconButton(
                                    onClick = {
                                        performHaptic(HapticEffect.SLIDER_STEP)
                                        host.setLocalHoverHeight(localHoverHeight + 0.01f, syncImmediately = true)
                                    },
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("world_hover_plus"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Add,
                                        contentDescription = stringResource(R.string.hover_height_increase_cd),
                                    )
                                }
                            }
                        }
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val hoverChipLabel = if (abs(localHoverHeight) > 0.004f) {
                        "${stringResource(R.string.hover_height_chip)} ${String.format(Locale.US, "%+.2fm", localHoverHeight)}"
                    } else {
                        stringResource(R.string.hover_height_chip)
                    }
                    FilterChip(
                        selected = showHoverPopover || abs(localHoverHeight) > 0.004f,
                        onClick = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            showHoverPopover = !showHoverPopover
                        },
                        shape = MaterialTheme.shapes.small,
                        label = { Text(hoverChipLabel) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("world_hover_chip"),
                    )
                    FilterChip(
                        selected = fly,
                        onClick = {
                            val nextFly = !fly
                            LinkpointHaptics.performToggle(hostWindowView, nextFly, hapticsEnabled)
                            fly = nextFly
                            if (!fly) {
                                upStepJob?.cancel()
                                stepUp = 0
                            }
                        },
                        shape = MaterialTheme.shapes.small,
                        label = { Text("Fly") },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("world_fly_chip"),
                    )
                    if (wornHuds.isNotEmpty()) {
                        Box {
                            FilterChip(
                                selected = displayedHud != null,
                                onClick = {
                                    performHaptic(HapticEffect.CHIP_TAP)
                                    if (wornHuds.size == 1) {
                                        val only = wornHuds[0].localId
                                        renderer.selectHud(if (displayedHud == only) null else only)
                                        displayedHud = renderer.displayedHudId
                                    } else {
                                        hudMenuOpen = true
                                    }
                                },
                                shape = MaterialTheme.shapes.small,
                                label = { Text("HUD") },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("world_hud_button"),
                            )
                            DropdownMenu(expanded = hudMenuOpen, onDismissRequest = { hudMenuOpen = false }) {
                                for (option in wornHuds) {
                                    DropdownMenuItem(
                                        text = { Text(if (displayedHud == option.localId) "${option.label} · shown" else option.label) },
                                        onClick = {
                                            renderer.selectHud(option.localId)
                                            displayedHud = renderer.displayedHudId
                                            hudMenuOpen = false
                                        },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text("None") },
                                    onClick = {
                                        renderer.selectHud(null)
                                        displayedHud = null
                                        hudMenuOpen = false
                                    },
                                )
                            }
                        }
                    }
                }
                }
            }

            // Persistent bottom-center HUD controls (visible Stand button when seated, quick-touch toast, & context sheet)
            if (isSeated || banner != null || pick != null) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(
                            start = 12.dp,
                            end = 12.dp,
                            top = 12.dp,
                            bottom = if (pick != null) 12.dp else 72.dp,
                        )
                        .widthIn(max = 480.dp)
                        .fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (isSeated) {
                        FilledTonalButton(
                            onClick = {
                                performHaptic(HapticEffect.CONFIRM)
                                host.session.standUp()
                            },
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = cs.tertiaryContainer.copy(alpha = 0.94f),
                                contentColor = cs.onTertiaryContainer,
                            ),
                            border = BorderStroke(1.dp, cs.tertiary.copy(alpha = 0.7f)),
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 128.dp, minHeight = 48.dp)
                                .testTag("world_stand_up_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.EventSeat,
                                contentDescription = null,
                                modifier = Modifier.padding(end = 6.dp),
                            )
                            Text("Stand", style = MaterialTheme.typography.titleSmall)
                        }
                    }

                    if (banner != null && pick == null) {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = cs.surface.copy(alpha = 0.92f),
                            contentColor = cs.onSurface,
                            border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.75f)),
                            modifier = Modifier.testTag("world_quick_touch_banner"),
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = banner.second,
                                    style = MaterialTheme.typography.labelMedium,
                                )
                                TextButton(
                                    onClick = {
                                        selectedPick = banner.first
                                        quickTouchBanner = null
                                        activeTool = ActiveWorldTool.NONE
                                    },
                                    modifier = Modifier.defaultMinSize(minHeight = 40.dp).testTag("world_quick_touch_open_sheet"),
                                ) { Text("Menu") }
                            }
                        }
                    }

                    if (pick != null) {
                        val complexityReport = pick.fullId?.let { renderer.avatarComplexityOf(it) }
                        WorldActionSheet(
                            host = host,
                            hit = pick,
                            avatarComplexity = complexityReport,
                            onFocusCamera = { pos ->
                                renderer.cameraRig.focusOn(pos)
                                camModeLabel = renderer.cameraRig.mode.label
                            },
                            onOpenBuildStudio = { targetHit, tab ->
                                selectedPick = null
                                buildStudioTarget = targetHit to tab
                                activeTool = ActiveWorldTool.BUILD_STUDIO
                            },
                            onDismiss = { selectedPick = null },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            if (pick == null) {
                when (activeTool) {
                    ActiveWorldTool.AREA_SEARCH -> AreaSearchPanel(
                        host = host,
                        onFocusTarget = { pos ->
                            renderer.cameraRig.focusOn(pos)
                            camModeLabel = renderer.cameraRig.mode.label
                        },
                        onClose = { activeTool = ActiveWorldTool.NONE },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 60.dp, end = 10.dp, start = 10.dp, bottom = hudBottomClearance)
                            .widthIn(max = 420.dp)
                            .fillMaxWidth(),
                    )
                    ActiveWorldTool.PHOTOTOOLS -> PhototoolsDrawer(
                        host = host,
                        cameraRig = renderer.cameraRig,
                        capturing = capturingPhoto,
                        captureStatus = captureStatus,
                        onCapture2d = { trigger2dSnapshot() },
                        onCapture360 = { trigger360Panorama() },
                        onHideHud = {
                            activeTool = ActiveWorldTool.NONE
                            onToggleZen()
                        },
                        onCameraChanged = { camModeLabel = renderer.cameraRig.mode.label },
                        onClose = { activeTool = ActiveWorldTool.NONE },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 60.dp, end = 10.dp, start = 10.dp, bottom = hudBottomClearance)
                            .widthIn(max = 400.dp)
                            .fillMaxWidth(),
                    )
                    ActiveWorldTool.VOICE_MIXER -> VoiceControlsSheet(
                        host = host,
                        onClose = { activeTool = ActiveWorldTool.NONE },
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(top = 112.dp, start = 10.dp, end = 10.dp, bottom = hudBottomClearance)
                            .widthIn(max = 400.dp)
                            .fillMaxWidth(),
                    )
                    ActiveWorldTool.RLVA_AUDIT -> RlvaAuditSheet(
                        host = host,
                        onClose = { activeTool = ActiveWorldTool.NONE },
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(top = 112.dp, start = 10.dp, end = 10.dp, bottom = hudBottomClearance)
                            .widthIn(max = 400.dp)
                            .fillMaxWidth(),
                    )
                    ActiveWorldTool.GESTURES -> WorldGesturesSheet(
                        host = host,
                        onClose = { activeTool = ActiveWorldTool.NONE },
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(top = 112.dp, start = 10.dp, end = 10.dp, bottom = hudBottomClearance)
                            .widthIn(max = 400.dp)
                            .fillMaxWidth(),
                    )
                    ActiveWorldTool.BUILD_STUDIO -> {
                        val targetHit = buildStudioTarget?.first
                        val initialTab = buildStudioTarget?.second ?: BuildStudioTab.CREATE
                        BuildStudioSheet(
                            host = host,
                            selectedObject = targetHit?.obj,
                            initialFaceIndex = targetHit?.faceIndex ?: -1,
                            initialTab = initialTab,
                            onClose = {
                                activeTool = ActiveWorldTool.NONE
                                buildStudioTarget = null
                            },
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 60.dp, end = 10.dp, start = 10.dp, bottom = hudBottomClearance)
                                .widthIn(max = 440.dp)
                                .fillMaxWidth(),
                        )
                    }
                    ActiveWorldTool.DIAGNOSTICS -> WorldDiagnosticsPanel(
                        host = host,
                        renderer = renderer,
                        filter = renderFilterState,
                        snapshot = diagnosticsSnapshot,
                        activeTab = diagnosticsTab,
                        onTabChange = { diagnosticsTab = it },
                        pickHits = diagnosticHits,
                        selectedHitIndex = selectedDiagnosticHitIndex,
                        inspectedObject = inspectedDiagnosticObj,
                        diagnosticPickMode = diagnosticPickMode,
                        onToggleDiagnosticPickMode = {
                            val next = !diagnosticPickMode
                            diagnosticPickMode = next
                            if (next) {
                                activeTool = ActiveWorldTool.NONE
                            }
                        },
                        onSelectPickHit = { idx ->
                            selectedDiagnosticHitIndex = idx
                            inspectedDiagnosticObj = diagnosticHits.getOrNull(idx)?.obj
                        },
                        onInspectObject = { obj ->
                            inspectedDiagnosticObj = obj
                            diagnosticsTab = DiagnosticsTab.INSPECT
                        },
                        onRefreshSnapshot = { snap ->
                            diagnosticsSnapshot = snap
                            renderFilterState = renderer.renderDebugFilter
                        },
                        onUpdateFilter = { updater ->
                            renderer.updateRenderDebugFilter(updater)
                            renderFilterState = renderer.renderDebugFilter
                            diagnosticsSnapshot = renderer.captureSceneDiagnostics(includeMeshIntegrityCheck = false)
                        },
                        onResetFilters = {
                            renderer.resetRenderDebugFilter(preserveMouselookPref = true)
                            renderFilterState = renderer.renderDebugFilter
                            diagnosticsSnapshot = renderer.captureSceneDiagnostics(includeMeshIntegrityCheck = false)
                        },
                        onFocusTarget = { pos ->
                            renderer.cameraRig.focusOn(pos)
                            camModeLabel = renderer.cameraRig.mode.label
                        },
                        onClose = { activeTool = ActiveWorldTool.NONE },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 60.dp, end = 10.dp, start = 10.dp, bottom = hudBottomClearance)
                            .widthIn(max = 440.dp)
                            .fillMaxWidth(),
                    )
                    ActiveWorldTool.GESTURES -> WorldGesturesSheet(
                        host = host,
                        onClose = { activeTool = ActiveWorldTool.NONE },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 60.dp, end = 10.dp, start = 10.dp, bottom = hudBottomClearance)
                            .widthIn(max = 400.dp)
                            .fillMaxWidth(),
                    )
                    ActiveWorldTool.NONE -> Unit
                }
            }

            // Persistent 3D local chat bar anchored at the bottom (lifts flush above soft keyboard via shell IME insets).
            if (chatBarVisible) {
                WorldChatBar(
                    host = host,
                    focusRequester = worldChatFocusRequester,
                    onOpenFullChat = onFocusChat,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                        .widthIn(max = 680.dp),
                )
            }
        }

        // Static opaque scrim during 6-face 360° panorama capture so 6 rapid camera flips never flash (WCAG 2.3.1).
        if (capturing360) {
            Surface(
                color = cs.background,
                contentColor = cs.onBackground,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("world_panorama_capture_scrim"),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.PanoramaPhotosphere,
                        contentDescription = null,
                        tint = cs.primary,
                        modifier = Modifier.size(40.dp),
                    )
                    Text(
                        text = "Capturing 360° Panorama",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    Text(
                        text = "Holding steady display while 6 cubemap views are rendered…",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
        }
    }
}

@Composable
private fun DirectionalPadButton(
    icon: ImageVector,
    label: String,
    interactionSource: MutableInteractionSource,
    onStepClick: () -> Unit,
    testTag: String,
) {
    val cs = MaterialTheme.colorScheme
    val performHaptic = rememberHapticPerformer()
    val isPressed by interactionSource.collectIsPressedAsState()
    LaunchedEffect(isPressed) {
        if (isPressed) {
            performHaptic(HapticEffect.MOVEMENT_PRESS)
        }
    }
    FilledTonalIconButton(
        onClick = onStepClick,
        interactionSource = interactionSource,
        colors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = cs.surface.copy(alpha = 0.80f),
            contentColor = cs.onSurface,
        ),
        modifier = Modifier
            .size(48.dp)
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .testTag(testTag),
    ) {
        Icon(imageVector = icon, contentDescription = label)
    }
}

private const val STEP_NUDGE_MS = 350L
private const val STEP_TURN_RAD = 0.28f
private const val CAMERA_ZOOM_STEP_METERS = 1.4f
private const val HUD_SCALE_STEP = 0.15f
