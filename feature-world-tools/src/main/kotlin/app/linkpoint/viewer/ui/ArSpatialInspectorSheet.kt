package app.linkpoint.viewer.ui

import android.content.Context
import android.view.SurfaceView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.metadataLineHeight
import app.linkpoint.viewer.theme.viewportDualToneStrokeColors
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedModalDialog
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.world.ArCoreAvailabilityProber
import app.linkpoint.viewer.world.ArCoreAvailabilityStatus
import app.linkpoint.viewer.world.ArCoreTrackingStatus
import app.linkpoint.viewer.world.ArSpatialFallbackReason
import app.linkpoint.viewer.world.ArSpatialInspectorReducer
import app.linkpoint.viewer.world.ArSpatialInspectorRenderer
import app.linkpoint.viewer.world.ArSpatialInspectorState
import app.linkpoint.viewer.world.ArSpatialInspectorSubject
import app.linkpoint.viewer.world.ArSpatialInspectorViewportRenderer
import app.linkpoint.viewer.world.ArSpatialMeshLod
import app.linkpoint.viewer.world.ArSpatialScalePreset
import app.linkpoint.viewer.world.FilamentBackendApi
import app.linkpoint.viewer.world.FilamentGraphicsApi
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.RenderMemoryTrimmable
import app.linkpoint.viewer.world.evaluateBuildStudioPreFlight
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlin.math.abs
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

private const val AR_INSPECTOR_DPAD_ORBIT_STEP_PX = 24f
private const val AR_INSPECTOR_DPAD_ZOOM_IN_FACTOR = 1.1f
private const val AR_INSPECTOR_DPAD_ZOOM_OUT_FACTOR = 0.9f

/**
 * Shared full-screen modal AR Spatial Inspector for Offline Build Studio linksets, pre-upload
 * `LLMesh` packages, and picked in-world `SimObject` linksets.
 *
 * Matches the approved Stitch mobile AR Spatial Inspector layout:
 * - Top floating pill bar with subject title, tabular metric dimensions + Land Impact, and 48dp close button.
 * - Unobstructed center AR/3D viewport with optional metric callout pills and surface placement ring.
 * - Bottom floating dock with segmented `Tabletop (1:N)` / `1:1 True Scale` toggle, conditional
 *   `LOD` selector (`High`, `Medium`, `Low`, `Lowest`) for mesh uploads, and 48dp action buttons
 *   (`Live Light Match`, `Bounds`, `Re-anchor` in AR mode; `Bounds` and `Reset View` in 3D fallback).
 *
 * Automatically falls back to an interactive 3D orbit studio viewport with a metric floor grid
 * when [ArCoreAvailabilityProber] reports unsupported or camera permission is denied.
 */
@Composable
fun ArSpatialInspectorSheet(
    subject: ArSpatialInspectorSubject,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    host: ViewerHost? = null,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    memoryBudgetProfile: MemoryBudgetProfile = host?.memoryBudgetProfile ?: MemoryBudgetProfile.forDevice(
        maxHeapBytes = 512L * 1024L * 1024L,
        totalDeviceRamBytes = 6L * 1024L * 1024L * 1024L,
        isLowRamDevice = false,
        deviceTier = deviceTier,
    ),
    assetCacheManager: AssetCacheManager? = null,
    gridKey: String = GridCacheKey.DEFAULT,
    requestedBackend: RenderEngineBackend = RenderEngineBackend.FILAMENT,
    filamentApiPreference: FilamentGraphicsApi = FilamentGraphicsApi.AUTO,
    trimEventFlow: StateFlow<ViewerHost.MemoryTrimEvent>? = null,
    registerAsActiveEngine: ((RenderMemoryTrimmable) -> Unit)? = null,
    unregisterAsActiveEngine: ((RenderMemoryTrimmable) -> Unit)? = null,
    prepareHostEnginesForLaunch: ((DeviceTier, MemoryBudgetProfile) -> Unit)? = null,
    availabilityProber: (suspend (Context) -> ArCoreAvailabilityStatus)? = null,
    initialPermissionGranted: Boolean? = null,
    hasRequestedCameraPermission: (() -> Boolean)? = null,
    markCameraPermissionRequested: (() -> Unit)? = null,
    cameraPermissionRequester: CameraPermissionRequester? = null,
    enableNativeRenderer: Boolean = true,
    rendererFactory: ((Context, DeviceTier) -> ArSpatialInspectorViewportRenderer?)? = null,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val effectiveAssetCacheManager = assetCacheManager ?: host?.caches
    val effectiveTrimEventFlow = trimEventFlow ?: host?.buildStudioTrimEvent
    val effectiveRegisterAsActiveEngine: ((RenderMemoryTrimmable) -> Unit)? = registerAsActiveEngine
        ?: remember(host) { host?.let { h -> { engine -> h.registerActiveRenderEngine(engine) } } }
    val effectiveUnregisterAsActiveEngine: ((RenderMemoryTrimmable) -> Unit)? = unregisterAsActiveEngine
        ?: remember(host) { host?.let { h -> { engine -> h.unregisterActiveRenderEngine(engine) } } }
    val effectivePrepareHostEnginesForLaunch: ((DeviceTier, MemoryBudgetProfile) -> Unit)? = prepareHostEnginesForLaunch
        ?: remember(host) {
            host?.let { h ->
                { tier, profile ->
                    val _ = h.prepareForOverlayRenderEngine(deviceTier = tier, profile = profile)
                }
            }
        }
    val effectiveHasRequestedCameraPermission: (() -> Boolean)? = hasRequestedCameraPermission
        ?: remember(host) { host?.let { h -> { h.hasRequestedCameraPermission() } } }
    val effectiveMarkCameraPermissionRequested: (() -> Unit)? = markCameraPermissionRequested
        ?: remember(host) { host?.let { h -> { h.markCameraPermissionRequested() } } }
    val renderSettings = rememberHostStudioRenderSettings(host)

    var state by remember(subject) {
        mutableStateOf(ArSpatialInspectorReducer.initial(subject, deviceTier = deviceTier))
    }

    val onCameraPermissionGranted: (String) -> Unit = {
        state = ArSpatialInspectorReducer.onArModeReady(state)
    }
    val onCameraPermissionDenied: (String) -> Unit = {
        state = ArSpatialInspectorReducer.onFallbackTo3DStudio(
            state = state,
            reason = ArSpatialFallbackReason.CAMERA_PERMISSION_DENIED,
        )
    }
    var localCameraPermissionRequested by remember { mutableStateOf(false) }
    val defaultCameraPermissionRequester = rememberCameraPermissionRequester(
        reason = CameraPermissionReason.AR_SPATIAL_INSPECTOR,
        hasRequestedPermission = {
            effectiveHasRequestedCameraPermission?.invoke() ?: localCameraPermissionRequested
        },
        markPermissionRequested = {
            localCameraPermissionRequested = true
            effectiveMarkCameraPermissionRequested?.invoke()
        },
        checkPermissionOverride = initialPermissionGranted?.let { granted -> { granted } },
        onGranted = onCameraPermissionGranted,
        onDenied = onCameraPermissionDenied,
    )
    cameraPermissionRequester?.updateHandlers(
        onGranted = onCameraPermissionGranted,
        onDenied = onCameraPermissionDenied,
    )
    val activeCameraPermissionRequester = cameraPermissionRequester ?: defaultCameraPermissionRequester
    var autoCameraRequestAttempted by remember(subject) { mutableStateOf(false) }
    var arCoreAvailability by remember(subject) { mutableStateOf<ArCoreAvailabilityStatus?>(null) }

    val requestCameraPermission: () -> Unit = {
        activeCameraPermissionRequester.request()
    }

    // Non-blocking ARCore capability probe; never stalls dialog opening.
    LaunchedEffect(subject, context, availabilityProber, activeCameraPermissionRequester) {
        val status = if (availabilityProber != null) {
            availabilityProber(context)
        } else {
            ArCoreAvailabilityProber.probe(context)
        }
        arCoreAvailability = status
        when (status) {
            ArCoreAvailabilityStatus.SUPPORTED_INSTALLED -> {
                if (activeCameraPermissionRequester.hasPermission()) {
                    state = ArSpatialInspectorReducer.onArModeReady(state)
                } else {
                    state = ArSpatialInspectorReducer.onFallbackTo3DStudio(
                        state = state,
                        reason = ArSpatialFallbackReason.CAMERA_PERMISSION_DENIED,
                    )
                    if (!autoCameraRequestAttempted) {
                        autoCameraRequestAttempted = true
                        requestCameraPermission()
                    }
                }
            }

            ArCoreAvailabilityStatus.SUPPORTED_NEEDS_INSTALL -> {
                state = ArSpatialInspectorReducer.onFallbackTo3DStudio(
                    state = state,
                    reason = ArSpatialFallbackReason.ARCORE_NEEDS_INSTALL,
                )
            }

            ArCoreAvailabilityStatus.UNSUPPORTED,
            ArCoreAvailabilityStatus.UNKNOWN,
            ArCoreAvailabilityStatus.CHECKING,
            -> {
                state = ArSpatialInspectorReducer.onFallbackTo3DStudio(
                    state = state,
                    reason = ArSpatialFallbackReason.ARCORE_UNSUPPORTED,
                )
            }
        }
    }

    val preFlight = remember(context, requestedBackend, filamentApiPreference, enableNativeRenderer) {
        if (!enableNativeRenderer) {
            null
        } else {
            evaluateBuildStudioPreFlight(
                context = context,
                requestedBackend = requestedBackend,
                filamentApiPreference = filamentApiPreference,
            )
        }
    }

    val activeRenderer: ArSpatialInspectorViewportRenderer? = remember(
        subject,
        // Engine construction consumes only physical memory facts from the profile. Its
        // tier-derived cache limits change with live tier selection but are not engine inputs.
        memoryBudgetProfile.maxHeapBytes,
        memoryBudgetProfile.totalDeviceRamBytes,
        memoryBudgetProfile.isLowRamDevice,
        effectiveAssetCacheManager,
        gridKey,
        preFlight,
        filamentApiPreference,
        rendererFactory,
    ) {
        val renderer = if (rendererFactory != null) {
            effectivePrepareHostEnginesForLaunch?.invoke(deviceTier, memoryBudgetProfile)
            rendererFactory(context, deviceTier)
        } else if (preFlight == null || !preFlight.isFilamentSupported) {
            null
        } else {
            effectivePrepareHostEnginesForLaunch?.invoke(deviceTier, memoryBudgetProfile)
            runCatching {
                ArSpatialInspectorRenderer(
                    context = context,
                    subject = subject,
                    deviceTier = deviceTier,
                    memoryBudgetProfile = memoryBudgetProfile,
                    assetCacheManager = effectiveAssetCacheManager,
                    gridKey = gridKey,
                    requestedFilamentApi = FilamentBackendApi.OPENGL_ES,
                    filamentApiPreference = filamentApiPreference,
                    settings = initialStudioRenderSettings(host),
                    onTrackingStatusChanged = { tracking ->
                        state = ArSpatialInspectorReducer.onTrackingStatusChanged(state, tracking)
                    },
                    onArSessionFailed = {
                        state = ArSpatialInspectorReducer.onFallbackTo3DStudio(
                            state = state,
                            reason = ArSpatialFallbackReason.SESSION_ERROR,
                        )
                    },
                )
            }.getOrNull()
        }
        renderer?.setPaused(!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
        renderer
    }

    LaunchedEffect(activeRenderer, deviceTier) {
        activeRenderer?.applyDeviceTier(deviceTier)
    }

    LaunchedEffect(activeRenderer, renderSettings) {
        activeRenderer?.updateSettings(renderSettings)
    }

    DisposableEffect(activeRenderer) {
        onDispose {
            activeRenderer?.destroy()
        }
    }

    DisposableEffect(activeRenderer, effectiveRegisterAsActiveEngine, effectiveUnregisterAsActiveEngine) {
        if (activeRenderer != null && effectiveRegisterAsActiveEngine != null) {
            effectiveRegisterAsActiveEngine(activeRenderer)
        }
        onDispose {
            if (activeRenderer != null && effectiveUnregisterAsActiveEngine != null) {
                effectiveUnregisterAsActiveEngine(activeRenderer)
            }
        }
    }

    val currentRenderer by rememberUpdatedState(activeRenderer)
    LaunchedEffect(effectiveTrimEventFlow, effectiveRegisterAsActiveEngine) {
        if (effectiveRegisterAsActiveEngine != null) return@LaunchedEffect
        val events = effectiveTrimEventFlow ?: return@LaunchedEffect
        events.drop(1).collect { event ->
            currentRenderer?.trimMemory(event.tier)
        }
    }

    val currentArCoreAvailability by rememberUpdatedState(arCoreAvailability)
    val currentCameraPermissionRequester by rememberUpdatedState(activeCameraPermissionRequester)
    val currentState by rememberUpdatedState(state)
    DisposableEffect(lifecycleOwner, activeRenderer) {
        // The renderer can be created while this owner is only STARTED. Camera capture must
        // wait for RESUMED, even before the first lifecycle callback arrives.
        activeRenderer?.setPaused(!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE,
                Lifecycle.Event.ON_STOP,
                -> activeRenderer?.setPaused(true)

                Lifecycle.Event.ON_RESUME -> {
                    if (currentArCoreAvailability == ArCoreAvailabilityStatus.SUPPORTED_INSTALLED) {
                        val hasCameraPermission = currentCameraPermissionRequester.hasPermission()
                        if (hasCameraPermission &&
                            !currentState.isArMode &&
                            currentState.fallbackReason == ArSpatialFallbackReason.CAMERA_PERMISSION_DENIED
                        ) {
                            state = ArSpatialInspectorReducer.onArModeReady(currentState)
                        } else if (!hasCameraPermission && currentState.isArMode) {
                            activeRenderer?.setArModeEnabled(false)
                            state = ArSpatialInspectorReducer.onFallbackTo3DStudio(
                                state = currentState,
                                reason = ArSpatialFallbackReason.CAMERA_PERMISSION_DENIED,
                            )
                        }
                    }
                    activeRenderer?.setPaused(false)
                }

                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(
        activeRenderer,
        state.isArMode,
        state.currentScale,
        state.selectedLod,
        state.liveLightMatchEnabled,
        state.showBoundsOverlay,
    ) {
        activeRenderer?.apply {
            setArModeEnabled(state.isArMode)
            setSubjectScale(state.currentScale)
            setSelectedLod(state.selectedLod)
            setLiveLightMatchEnabled(state.liveLightMatchEnabled)
            setShowBoundsOverlay(state.showBoundsOverlay)
        }
    }

    val softKeyLeftLabel = stringResource(
        if (state.isArMode) {
            FeatureWorldToolsR.string.ar_inspector_action_reanchor
        } else {
            FeatureWorldToolsR.string.ar_inspector_action_reset_view
        },
    )

    ThemedModalDialog(
        onDismissRequest = onDismiss,
        paneTitle = stringResource(FeatureWorldToolsR.string.ar_inspector_viewport_cd, subject.title),
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
        softKeyLeft = SoftKeyAction(
            label = softKeyLeftLabel,
            onInvoke = {
                if (state.isArMode) {
                    activeRenderer?.requestReanchor()
                } else {
                    activeRenderer?.reset3dCamera()
                }
            },
        ),
    ) { dismiss ->
        ArSpatialInspectorContent(
            subject = subject,
            state = state,
            renderer = activeRenderer,
            onDismiss = dismiss,
            onSelectScalePreset = { preset ->
                state = ArSpatialInspectorReducer.selectScalePreset(state, preset)
            },
            onPinchScale = { zoomRatio ->
                if (state.isArMode) {
                    state = ArSpatialInspectorReducer.applyPinchScale(state, zoomRatio)
                } else {
                    activeRenderer?.zoom3dCamera(zoomRatio)
                }
            },
            onDragRotate = { dx, dy ->
                if (state.isArMode) {
                    activeRenderer?.adjustAnchorYaw(dx * 0.008f)
                } else {
                    activeRenderer?.orbit3dCamera(dx, dy)
                }
            },
            onTapAnchor = { x, y ->
                if (state.isArMode) {
                    activeRenderer?.requestTapAnchor(x, y)
                }
            },
            onSelectLod = { lod ->
                state = ArSpatialInspectorReducer.selectLod(state, lod)
            },
            onToggleLiveLightMatch = {
                state = ArSpatialInspectorReducer.toggleLiveLightMatch(state)
            },
            onToggleBoundsOverlay = {
                state = ArSpatialInspectorReducer.toggleBoundsOverlay(state)
            },
            onReanchor = {
                activeRenderer?.requestReanchor()
            },
            onReset3dView = {
                activeRenderer?.reset3dCamera()
            },
            onRetryCameraPermission = requestCameraPermission,
            modifier = modifier,
        )
    }
}

@Composable
fun ArSpatialInspectorContent(
    subject: ArSpatialInspectorSubject,
    state: ArSpatialInspectorState,
    renderer: ArSpatialInspectorViewportRenderer?,
    onDismiss: () -> Unit,
    onSelectScalePreset: (ArSpatialScalePreset) -> Unit,
    onPinchScale: (Float) -> Unit,
    onDragRotate: (Float, Float) -> Unit,
    onTapAnchor: (Float, Float) -> Unit,
    onSelectLod: (ArSpatialMeshLod) -> Unit,
    onToggleLiveLightMatch: () -> Unit,
    onToggleBoundsOverlay: () -> Unit,
    onReanchor: () -> Unit,
    onReset3dView: () -> Unit,
    modifier: Modifier = Modifier,
    onRetryCameraPermission: () -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val viewportCd = stringResource(FeatureWorldToolsR.string.ar_inspector_viewport_cd, subject.title)
    val dimX = LocaleFormatters.formatDecimal(subject.boundsSizeMeters.x, decimals = 2)
    val dimY = LocaleFormatters.formatDecimal(subject.boundsSizeMeters.y, decimals = 2)
    val dimZ = LocaleFormatters.formatDecimal(subject.boundsSizeMeters.z, decimals = 2)
    val subtitle = if (subject.landImpact != null) {
        stringResource(
            FeatureWorldToolsR.string.ar_inspector_dimensions_with_li_format,
            dimX,
            dimY,
            dimZ,
            subject.landImpact!!,
        )
    } else {
        stringResource(
            ViewerResourceBridge.stringResByName("ar_inspector_dimensions_format", "%1\$s x %2\$s x %3\$s m"),
            dimX,
            dimY,
            dimZ,
        )
    }

    var viewportSize by remember { mutableStateOf(IntSize.Zero) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(cs.scrim)
            .imePadding()
            .testTag("ar_spatial_inspector_sheet"),
    ) {
        // Full-bleed AR / 3D Studio Filament viewport
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { viewportSize = it }
                .semantics { contentDescription = viewportCd }
                .linkpointDpadCapture(
                    shape = RectangleShape,
                    onCapturedKeyEvent = { event ->
                        if (event.type != KeyEventType.KeyDown) {
                            false
                        } else {
                            when (classifyKeypadZoomKey(event.key, event.type)) {
                                KeypadZoomAction.ZOOM_IN -> {
                                    onPinchScale(AR_INSPECTOR_DPAD_ZOOM_IN_FACTOR)
                                    return@linkpointDpadCapture true
                                }

                                KeypadZoomAction.ZOOM_OUT -> {
                                    onPinchScale(AR_INSPECTOR_DPAD_ZOOM_OUT_FACTOR)
                                    return@linkpointDpadCapture true
                                }

                                null -> Unit
                            }
                            when (event.key) {
                                Key.DirectionLeft -> {
                                    onDragRotate(-AR_INSPECTOR_DPAD_ORBIT_STEP_PX, 0f)
                                    true
                                }

                                Key.DirectionRight -> {
                                    onDragRotate(AR_INSPECTOR_DPAD_ORBIT_STEP_PX, 0f)
                                    true
                                }

                                Key.DirectionUp -> {
                                    onDragRotate(0f, -AR_INSPECTOR_DPAD_ORBIT_STEP_PX)
                                    true
                                }

                                Key.DirectionDown -> {
                                    onDragRotate(0f, AR_INSPECTOR_DPAD_ORBIT_STEP_PX)
                                    true
                                }

                                Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.Five -> {
                                    if (state.isArMode) {
                                        onTapAnchor(viewportSize.width / 2f, viewportSize.height / 2f)
                                        true
                                    } else {
                                        false
                                    }
                                }

                                else -> false
                            }
                        }
                    },
                )
                .pointerInput(state.isArMode) {
                    // ui-audio-quiet: 3D AR viewport surface tap delegates anchor placement to caller
                    detectTapGestures(
                        onTap = { offset -> onTapAnchor(offset.x, offset.y) },
                    )
                }
                .pointerInput(state.isArMode) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        if (abs(zoom - 1f) > 0.004f) {
                            onPinchScale(zoom)
                        }
                        if (abs(pan.x) > 0.5f || abs(pan.y) > 0.5f) {
                            onDragRotate(pan.x, pan.y)
                        }
                    }
                }
                .testTag("ar_spatial_inspector_viewport"),
        ) {
            if (renderer != null) {
                AndroidView(
                    factory = { viewCtx ->
                        SurfaceView(viewCtx).also { sv -> renderer.attach(sv) }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                // Non-GL / Robolectric preview backdrop showing studio gradient.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.radialGradient(
                                colors = listOf(cs.surfaceContainer, cs.scrim),
                            ),
                        )
                        .testTag("ar_spatial_inspector_fallback_canvas"),
                )
            }
        }

        // Height-aware overlay chrome layered over the full-bleed viewport
        val density = LocalLinkpointDensity.current
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .imePadding(),
        ) {
            val isCompactHeight = LocalWindowLayoutClass.current.isCompactHeight ||
                currentLinkpointWindowClass().isCompactHeight
            val horizontalChromePadding = if (isCompactHeight) density.cardPadding else density.sectionSpacing
            val dockMaxHeight = (maxHeight * 0.42f).coerceAtLeast(116.dp)

            Column(
                modifier = Modifier.fillMaxSize(),
            ) {
                // Top Header Slot: stacked pill bar + conditional status/fallback badge
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .safeTopBarPadding()
                        .padding(
                            start = horizontalChromePadding,
                            end = horizontalChromePadding,
                            top = if (isCompactHeight) LocalLinkpointDensity.current.compactSpacing else density.cardPadding,
                            bottom = if (isCompactHeight) LocalLinkpointDensity.current.microSpacing else density.listSpacing,
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(if (isCompactHeight) density.compactSpacing else density.listSpacing),
                ) {
                    ArInspectorTopPill(
                        title = subject.title,
                        subtitle = subtitle,
                        onDismiss = onDismiss,
                        isCompactHeight = isCompactHeight,
                    )

                    val statusText = resolveInspectorStatusText(state)
                    if (statusText != null) {
                        ThemedSurface(
                            role = ThemedSurfaceRole.BADGE,
                            containerColor = cs.hudOverlaySurface(look),
                            borderColor = cs.hudOverlayBorderColor(look),
                            modifier = Modifier.testTag(
                                if (state.isArMode) {
                                    "ar_spatial_inspector_ar_status_pill"
                                } else {
                                    "ar_spatial_inspector_fallback_badge"
                                },
                            ),
                        ) {
                            val contentCs = MaterialTheme.colorScheme
                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (state.isArMode) contentCs.primary else contentCs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(
                                    horizontal = density.menuItemHorizontalPadding,
                                    vertical = if (isCompactHeight) LocalLinkpointDensity.current.microSpacing else LocalLinkpointDensity.current.compactSpacing,
                                ),
                            )
                        }
                    }
                }

                // Weighted non-clickable center slot so viewport gestures pass through
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    if (state.showBoundsOverlay) {
                        ArInspectorMetricCallouts(
                            dimX = dimX,
                            dimY = dimY,
                            dimZ = dimZ,
                            showReticleRing = state.isArMode && renderer == null,
                            isCompactHeight = isCompactHeight,
                            modifier = Modifier.testTag("ar_spatial_inspector_metric_callouts"),
                        )
                    }
                }

                // Bottom Floating Dock
                ArInspectorBottomDock(
                    subject = subject,
                    state = state,
                    isCompactHeight = isCompactHeight,
                    onSelectScalePreset = onSelectScalePreset,
                    onSelectLod = onSelectLod,
                    onToggleLiveLightMatch = onToggleLiveLightMatch,
                    onToggleBoundsOverlay = onToggleBoundsOverlay,
                    onReanchor = onReanchor,
                    onReset3dView = onReset3dView,
                    onRetryCameraPermission = onRetryCameraPermission,
                    modifier = Modifier
                        .safeBottomBarPadding()
                        .padding(
                            start = horizontalChromePadding,
                            end = horizontalChromePadding,
                            top = if (isCompactHeight) LocalLinkpointDensity.current.microSpacing else density.listSpacing,
                            bottom = if (isCompactHeight) density.listSpacing else density.sectionSpacing,
                        )
                        .then(
                            if (isCompactHeight) {
                                Modifier.heightIn(max = dockMaxHeight)
                            } else {
                                Modifier
                            },
                        ),
                )
            }
        }
    }
}

@Composable
private fun ArInspectorTopPill(
    title: String,
    subtitle: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    isCompactHeight: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val closeCd = stringResource(FeatureWorldToolsR.string.ar_inspector_close_cd)
    val density = LocalLinkpointDensity.current
    val verticalPadding = if (isCompactHeight) 6.dp else density.menuItemVerticalPadding
    ThemedHudSurface(
        containerColorOverride = cs.hudOverlaySurface(look),
        modifier = modifier
            .fillMaxWidth()
            .testTag("ar_spatial_inspector_top_pill"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = density.controlHorizontalPadding,
                    end = density.textButtonHorizontalPadding,
                    top = verticalPadding,
                    bottom = verticalPadding,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = density.textButtonHorizontalPadding),
                verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("ar_spatial_inspector_title"),
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("ar_spatial_inspector_subtitle"),
                )
            }
            ThemedIconButton(
                onClick = onDismiss,
                minSize = 48.dp,
                sound = UiInteractionSound.DRAWER_CLOSE,
                modifier = Modifier
                    .semantics { contentDescription = closeCd }
                    .testTag("ar_spatial_inspector_close_btn"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Close,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun ArInspectorMetricCallouts(
    dimX: String,
    dimY: String,
    dimZ: String,
    showReticleRing: Boolean,
    isCompactHeight: Boolean,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val reticleColors = cs.viewportDualToneStrokeColors(
        strokeColor = cs.primary,
        look = look,
        extra = lp,
        preferredStrokeAlpha = 0.8f,
    )
    val density = LocalLinkpointDensity.current
    BoxWithConstraints(
        modifier = modifier.padding(horizontal = density.cardPadding),
        contentAlignment = Alignment.Center,
    ) {
        val minCalloutHeight = 28.dp * currentEffectiveFontScale().coerceAtLeast(1f)
        if (constraints.hasBoundedHeight && maxHeight < minCalloutHeight) {
            return@BoxWithConstraints
        }
        val density = LocalLinkpointLook.current.densityTokens
        val useCompactRow = shouldUseCompactInspectorCalloutRow(
            isCompactHeight = isCompactHeight,
            availableHeight = maxHeight,
        )
        if (useCompactRow) {
            LinkpointHorizontalScrollStrip(
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MetricCalloutPill(
                    text = stringResource(ViewerResourceBridge.stringResByName("ar_inspector_metric_callout_format", "%1\$s m"), dimX),
                    modifier = Modifier.testTag("ar_spatial_inspector_dim_x"),
                    compact = true,
                )
                MetricCalloutPill(
                    text = stringResource(ViewerResourceBridge.stringResByName("ar_inspector_metric_callout_format", "%1\$s m"), dimY),
                    modifier = Modifier.testTag("ar_spatial_inspector_dim_y"),
                    compact = true,
                )
                MetricCalloutPill(
                    text = stringResource(ViewerResourceBridge.stringResByName("ar_inspector_metric_callout_format", "%1\$s m"), dimZ),
                    modifier = Modifier.testTag("ar_spatial_inspector_dim_z"),
                    compact = true,
                )
            }
        } else {
            val containerWidth = minOf(290.dp, maxWidth)
            val containerHeight = minOf(220.dp, maxHeight)
            val canShowReticle = showReticleRing && containerHeight >= 160.dp && containerWidth >= 240.dp
            Box(
                modifier = Modifier.size(width = containerWidth, height = containerHeight),
                contentAlignment = Alignment.Center,
            ) {
                if (canShowReticle) {
                    Canvas(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = density.sectionSpacing)
                            .size(width = 240.dp, height = 88.dp),
                    ) {
                        val strokePx = 1.5.dp.toPx()
                        val haloStrokePx = strokePx + 2.dp.toPx()
                        val halfHalo = haloStrokePx / 2f
                        val ovalTopLeft = Offset(halfHalo, halfHalo)
                        val ovalSize = Size(size.width - haloStrokePx, size.height - haloStrokePx)
                        drawOval(
                            color = reticleColors.halo,
                            topLeft = ovalTopLeft,
                            size = ovalSize,
                            style = Stroke(width = haloStrokePx),
                        )
                        drawOval(
                            color = reticleColors.stroke,
                            topLeft = ovalTopLeft,
                            size = ovalSize,
                            style = Stroke(width = strokePx),
                        )
                    }
                }
                // Width (X) at bottom center
                MetricCalloutPill(
                    text = stringResource(ViewerResourceBridge.stringResByName("ar_inspector_metric_callout_format", "%1\$s m"), dimX),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .testTag("ar_spatial_inspector_dim_x"),
                )
                // Depth (Y) at center right
                MetricCalloutPill(
                    text = stringResource(ViewerResourceBridge.stringResByName("ar_inspector_metric_callout_format", "%1\$s m"), dimY),
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .testTag("ar_spatial_inspector_dim_y"),
                )
                // Height (Z) at top left
                MetricCalloutPill(
                    text = stringResource(ViewerResourceBridge.stringResByName("ar_inspector_metric_callout_format", "%1\$s m"), dimZ),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .testTag("ar_spatial_inspector_dim_z"),
                )
            }
        }
    }
}

@Composable
private fun MetricCalloutPill(
    text: String,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        containerColor = cs.hudOverlaySurface(look),
        borderColor = cs.hudOverlayBorderColor(look),
        modifier = modifier,
    ) {
        val contentCs = MaterialTheme.colorScheme
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFeatureSettings = "tnum",
                lineHeight = metadataLineHeight(MaterialTheme.typography.labelSmall.fontSize, 18.sp),
            ),
            color = contentCs.primary,
            // The center slot can be only one metadata line tall in landscape.
            // Keep the full text metrics; reclaim padding from non-interactive callouts.
            modifier = Modifier.padding(
                horizontal = LocalLinkpointDensity.current.listSpacing,
                vertical = if (compact) 0.dp else LocalLinkpointDensity.current.microSpacing,
            ),
        )
    }
}

@Composable
private fun ArInspectorBottomDock(
    subject: ArSpatialInspectorSubject,
    state: ArSpatialInspectorState,
    isCompactHeight: Boolean,
    onSelectScalePreset: (ArSpatialScalePreset) -> Unit,
    onSelectLod: (ArSpatialMeshLod) -> Unit,
    onToggleLiveLightMatch: () -> Unit,
    onToggleBoundsOverlay: () -> Unit,
    onReanchor: () -> Unit,
    onReset3dView: () -> Unit,
    onRetryCameraPermission: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    ThemedHudSurface(
        containerColorOverride = cs.hudOverlaySurface(look),
        modifier = modifier
            .fillMaxWidth()
            .testTag("ar_spatial_inspector_bottom_dock"),
    ) {
        val density = LocalLinkpointDensity.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(if (isCompactHeight) density.listSpacing else density.cardPadding),
            verticalArrangement = Arrangement.spacedBy(
                if (isCompactHeight) look.densityTokens.compactSpacing else look.densityTokens.listSpacing,
            ),
        ) {
            // Row 1: Segmented Scale Toggle (AR mode only)
            if (state.isArMode) {
                val tabletopLabel = stringResource(
                    FeatureWorldToolsR.string.ar_inspector_scale_tabletop_format,
                    state.tabletopRatioBadge,
                )
                val tabletopCd = stringResource(
                    FeatureWorldToolsR.string.ar_inspector_scale_tabletop_cd,
                    state.tabletopRatioBadge,
                )
                val trueScaleLabel = stringResource(FeatureWorldToolsR.string.ar_inspector_scale_true)
                val trueScaleCd = stringResource(FeatureWorldToolsR.string.ar_inspector_scale_true_cd)

                ThemedSegmentedSelector(
                    options = listOf(
                        ThemedSegmentedOption(
                            value = ArSpatialScalePreset.TABLETOP,
                            label = tabletopLabel,
                            contentDescription = tabletopCd,
                            testTag = "ar_spatial_inspector_scale_tabletop",
                        ),
                        ThemedSegmentedOption(
                            value = ArSpatialScalePreset.TRUE_SCALE,
                            label = trueScaleLabel,
                            contentDescription = trueScaleCd,
                            testTag = "ar_spatial_inspector_scale_true",
                        ),
                    ),
                    selectedValue = state.scalePreset,
                    onSelect = onSelectScalePreset,
                    role = Role.RadioButton,
                    fillMaxWidth = true,
                    scrollable = false,
                    compact = true,
                    minTouchTargetHeight = 48.dp,
                    containerTestTag = "ar_spatial_inspector_scale_toggle",
                )
            }

            // Row 2: Compact LOD Selector (only for AssetInspection.Mesh uploads)
            if (subject.supportsLodSwitching) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = LocalLinkpointDensity.current.microSpacing)
                        .testTag("ar_spatial_inspector_lod_row"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                ) {
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("ar_inspector_lod_label", "LOD")),
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurfaceVariant,
                    )
                    LinkpointHorizontalScrollStrip(
                        modifier = Modifier
                            .weight(1f)
                            .selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                    ) {
                        for (lod in ArSpatialMeshLod.entries) {
                            val label = when (lod) {
                                ArSpatialMeshLod.HIGH -> stringResource(FeatureWorldToolsR.string.ar_inspector_lod_high)
                                ArSpatialMeshLod.MEDIUM -> stringResource(FeatureWorldToolsR.string.ar_inspector_lod_medium)
                                ArSpatialMeshLod.LOW -> stringResource(FeatureWorldToolsR.string.ar_inspector_lod_low)
                                ArSpatialMeshLod.LOWEST -> stringResource(FeatureWorldToolsR.string.ar_inspector_lod_lowest)
                            }
                            val lodCd = stringResource(FeatureWorldToolsR.string.ar_inspector_lod_option_cd, label)
                            val isSelected = state.selectedLod == lod
                            ThemedChip(
                                label = label,
                                selected = isSelected,
                                role = Role.RadioButton,
                                contentDescription = lodCd,
                                onClick = { onSelectLod(lod) },
                                modifier = Modifier.testTag("ar_spatial_inspector_lod_${lod.name.lowercase()}"),
                            )
                        }
                    }
                }
            }

            // Row 3: Action Buttons (48dp touch targets; hides AR surface controls in 3D fallback)
            LinkpointHorizontalScrollStrip(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ar_spatial_inspector_actions_row"),
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
            ) {
                if (state.isArMode) {
                    InspectorDockActionPill(
                        label = stringResource(FeatureWorldToolsR.string.ar_inspector_action_live_light),
                        contentDescriptionText = stringResource(FeatureWorldToolsR.string.ar_inspector_action_live_light_cd),
                        icon = LinkpointIcons.World.EnvironmentSun,
                        active = state.liveLightMatchEnabled,
                        onClick = onToggleLiveLightMatch,
                        modifier = Modifier.testTag("ar_spatial_inspector_live_light_btn"),
                    )
                }
                InspectorDockActionPill(
                    label = stringResource(FeatureWorldToolsR.string.ar_inspector_action_bounds),
                    contentDescriptionText = stringResource(FeatureWorldToolsR.string.ar_inspector_action_bounds_cd),
                    icon = LinkpointIcons.Inventory.Object,
                    active = state.showBoundsOverlay,
                    onClick = onToggleBoundsOverlay,
                    modifier = Modifier.testTag("ar_spatial_inspector_bounds_btn"),
                )
                if (state.isArMode) {
                    InspectorDockActionPill(
                        label = stringResource(FeatureWorldToolsR.string.ar_inspector_action_reanchor),
                        contentDescriptionText = stringResource(FeatureWorldToolsR.string.ar_inspector_action_reanchor_cd),
                        icon = LinkpointIcons.World.TargetCrosshair,
                        active = false,
                        onClick = onReanchor,
                        modifier = Modifier.testTag("ar_spatial_inspector_reanchor_btn"),
                    )
                } else {
                    if (state.fallbackReason == ArSpatialFallbackReason.CAMERA_PERMISSION_DENIED) {
                        InspectorDockActionPill(
                            label = stringResource(FeatureWorldToolsR.string.ar_inspector_action_retry_camera),
                            contentDescriptionText = stringResource(FeatureWorldToolsR.string.ar_inspector_action_retry_camera_cd),
                            icon = LinkpointIcons.Media.Camera,
                            active = false,
                            onClick = onRetryCameraPermission,
                            modifier = Modifier.testTag("ar_spatial_inspector_retry_camera_btn"),
                        )
                    }
                    InspectorDockActionPill(
                        label = stringResource(FeatureWorldToolsR.string.ar_inspector_action_reset_view),
                        contentDescriptionText = stringResource(FeatureWorldToolsR.string.ar_inspector_action_reset_view_cd),
                        icon = LinkpointIcons.Action.Refresh,
                        active = false,
                        onClick = onReset3dView,
                        modifier = Modifier.testTag("ar_spatial_inspector_reset_view_btn"),
                    )
                }
            }
        }
    }
}

@Composable
private fun InspectorDockActionPill(
    label: String,
    contentDescriptionText: String,
    icon: ImageVector,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ThemedChip(
        label = label,
        icon = icon,
        active = active,
        checked = active,
        role = Role.Button,
        contentDescription = contentDescriptionText,
        onClick = onClick,
        modifier = modifier,
    )
}

@Composable
private fun resolveInspectorStatusText(state: ArSpatialInspectorState): String? {
    if (!state.isArMode) {
        return when (state.fallbackReason) {
            ArSpatialFallbackReason.CAMERA_PERMISSION_DENIED ->
                stringResource(ViewerResourceBridge.stringResByName("ar_inspector_fallback_badge_camera_denied", "3D Studio View · Camera permission denied"))

            ArSpatialFallbackReason.ARCORE_NEEDS_INSTALL ->
                stringResource(FeatureWorldToolsR.string.ar_inspector_fallback_badge_needs_install)

            ArSpatialFallbackReason.SESSION_ERROR ->
                stringResource(FeatureWorldToolsR.string.ar_inspector_fallback_badge_session_error)

            ArSpatialFallbackReason.ARCORE_UNSUPPORTED,
            null,
            -> stringResource(FeatureWorldToolsR.string.ar_inspector_fallback_badge_unsupported)
        }
    }
    return when (state.arTrackingStatus) {
        ArCoreTrackingStatus.ANCHORED -> stringResource(FeatureWorldToolsR.string.ar_inspector_status_anchored)

        ArCoreTrackingStatus.SURFACE_READY -> stringResource(FeatureWorldToolsR.string.ar_inspector_status_ready)

        ArCoreTrackingStatus.TRACKING_LOST -> stringResource(FeatureWorldToolsR.string.ar_inspector_status_tracking_lost)

        ArCoreTrackingStatus.SCANNING_SURFACES,
        ArCoreTrackingStatus.INITIALIZING,
        ArCoreTrackingStatus.INACTIVE,
        -> stringResource(FeatureWorldToolsR.string.ar_inspector_status_scanning)
    }
}
