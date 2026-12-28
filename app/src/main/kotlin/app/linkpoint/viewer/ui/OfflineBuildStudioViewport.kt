package app.linkpoint.viewer.ui

import android.content.Context
import android.view.MotionEvent
import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.PickHit
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.world.BuildStudioAsyncAssetResolver
import app.linkpoint.viewer.world.BuildStudioCameraState
import app.linkpoint.viewer.world.BuildStudioPreFlightDecision
import app.linkpoint.viewer.world.BuildStudioViewportRenderer
import app.linkpoint.viewer.world.DressingRoomLightingPreset
import app.linkpoint.viewer.world.FilamentGraphicsApi
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.OfflineBuildStudioRenderer
import app.linkpoint.viewer.world.OfflineBuildStudioSession
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.RenderMemoryTrimmable
import app.linkpoint.viewer.world.StudioRenderSettings
import app.linkpoint.viewer.world.VSyncMode
import app.linkpoint.viewer.world.evaluateBuildStudioPreFlight
import app.linkpoint.viewer.world.shared.GizmoMode
import app.linkpoint.viewer.world.shared.ViewportGizmoCallbacks
import app.linkpoint.viewer.world.shared.ViewportGizmoConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import java.util.UUID
import kotlin.math.hypot

internal val ViewerHost.buildStudioTrimEvent: StateFlow<ViewerHost.MemoryTrimEvent>
    get() = dressingRoomTrimEvent

internal fun initialStudioRenderSettings(host: ViewerHost?): StudioRenderSettings = if (host == null) {
    StudioRenderSettings()
} else {
    StudioRenderSettings(
        batterySaverEnabled = host.batterySaverEnabled.value,
        frameRateCap = host.frameRateCap.value,
        vsyncMode = host.vsyncMode.value,
    )
}

@Composable
internal fun rememberHostStudioRenderSettings(host: ViewerHost?): StudioRenderSettings {
    val fallbackBatterySaverFlow = remember { MutableStateFlow(false) }
    val fallbackFrameRateCapFlow = remember { MutableStateFlow(FrameRateCap.AUTO) }
    val fallbackVsyncModeFlow = remember { MutableStateFlow(VSyncMode.ADAPTIVE) }
    val batterySaverFlow = host?.batterySaverEnabled ?: fallbackBatterySaverFlow
    val frameRateCapFlow = host?.frameRateCap ?: fallbackFrameRateCapFlow
    val vsyncModeFlow = host?.vsyncMode ?: fallbackVsyncModeFlow
    val batterySaverEnabled by batterySaverFlow.collectAsStateWithLifecycle()
    val frameRateCap by frameRateCapFlow.collectAsStateWithLifecycle()
    val vsyncMode by vsyncModeFlow.collectAsStateWithLifecycle()
    return remember(batterySaverEnabled, frameRateCap, vsyncMode) {
        StudioRenderSettings(
            batterySaverEnabled = batterySaverEnabled,
            frameRateCap = frameRateCap,
            vsyncMode = vsyncMode,
        )
    }
}

internal fun handleBuildStudioTrimEvent(
    tier: MemoryTrimTier,
    onNormalTrim: (MemoryTrimTier) -> Unit,
    onAggressiveTrim: () -> Unit,
) {
    if (tier.isAggressive) {
        onAggressiveTrim()
    } else {
        onNormalTrim(tier)
    }
}

/**
 * Strictly offline Compose viewport hosting [OfflineBuildStudioRenderer] and [ViewportGizmoOverlay].
 *
 * Evaluates [evaluateBuildStudioPreFlight] before touching native Filament JNI, releases all
 * Filament handles deterministically via [DisposableEffect], pauses the `Choreographer` loop when
 * hidden/backgrounded, applies runtime [DeviceTier] changes in-place without engine teardown,
 * forwards host memory-trim events, and delegates unsupported GPU/fallback states to [fallbackContent].
 */
@Composable
internal fun OfflineBuildStudioViewport(
    session: OfflineBuildStudioSession,
    deviceTier: DeviceTier,
    memoryBudgetProfile: MemoryBudgetProfile,
    cameraState: BuildStudioCameraState,
    onCameraChange: (BuildStudioCameraState) -> Unit,
    gizmoConfig: ViewportGizmoConfig,
    gizmoCallbacks: ViewportGizmoCallbacks,
    onGizmoModeChange: (GizmoMode) -> Unit,
    onGizmoCoordFrameToggle: () -> Unit,
    onGizmoSnapToggle: () -> Unit,
    onPickHit: (PickHit?) -> Unit,
    viewportContentDescription: String,
    modifier: Modifier = Modifier,
    boxSelectEnabled: Boolean = false,
    copySelectionEnabled: Boolean = false,
    selectedCount: Int = 0,
    onMarqueeSelect: (List<Long>) -> Unit = {},
    onGroundTap: ((app.linkpoint.core.scene.Vec3) -> Unit)? = null,
    marqueeCandidateFilter: ((app.linkpoint.core.scene.SimObject, app.linkpoint.core.scene.Vec3) -> Boolean)? = null,
    onMeasureReset: () -> Unit = {},
    onMeasureSwapPins: () -> Unit = {},
    onMeasureAvatarSilhouetteToggle: () -> Unit = {},
    onMeasureAvatarHeightCycle: () -> Unit = {},
    assetCacheManager: AssetCacheManager? = null,
    localAssetStore: StudioLocalAssetStore? = null,
    gridKey: String = GridCacheKey.DEFAULT,
    projectBaseMaterialProvider: ((UUID) -> GltfMaterial?)? = null,
    projectMeshBytesProvider: ((UUID) -> ByteArray?)? = null,
    projectSculptBytesProvider: ((UUID) -> ByteArray?)? = null,
    assetResolver: BuildStudioAsyncAssetResolver? = null,
    lightingPreset: DressingRoomLightingPreset = DressingRoomLightingPreset.SOFT_STUDIO,
    sceneGeometryVersion: Int = 0,
    sceneTransformVersion: Int = 0,
    projectAssetsVersion: Int = 0,
    paused: Boolean = false,
    forceFallback: Boolean = false,
    requestedBackend: RenderEngineBackend = RenderEngineBackend.FILAMENT,
    filamentApiPreference: FilamentGraphicsApi = FilamentGraphicsApi.AUTO,
    renderSettings: StudioRenderSettings = StudioRenderSettings(),
    trimEventFlow: StateFlow<ViewerHost.MemoryTrimEvent>? = null,
    registerAsActiveEngine: ((RenderMemoryTrimmable) -> Unit)? = null,
    unregisterAsActiveEngine: ((RenderMemoryTrimmable) -> Unit)? = null,
    prepareHostEnginesForLaunch: ((DeviceTier, MemoryBudgetProfile) -> Unit)? = null,
    preFlightEvaluator: ((Context, RenderEngineBackend, FilamentGraphicsApi) -> BuildStudioPreFlightDecision)? = null,
    rendererFactory: ((Context, BuildStudioPreFlightDecision) -> BuildStudioViewportRenderer)? = null,
    fallbackContent: @Composable () -> Unit = {},
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val preFlight = remember(context, requestedBackend, filamentApiPreference, preFlightEvaluator) {
        if (preFlightEvaluator != null) {
            preFlightEvaluator(context, requestedBackend, filamentApiPreference)
        } else {
            evaluateBuildStudioPreFlight(
                context = context,
                requestedBackend = requestedBackend,
                filamentApiPreference = filamentApiPreference,
            )
        }
    }
    var trimmedToFallback by remember(preFlight, forceFallback) { mutableStateOf(false) }

    val rendererHolder = remember(
        session,
        memoryBudgetProfile,
        assetCacheManager,
        localAssetStore,
        gridKey,
        projectBaseMaterialProvider,
        projectMeshBytesProvider,
        projectSculptBytesProvider,
        assetResolver,
        preFlight,
        filamentApiPreference,
        forceFallback,
        trimmedToFallback,
        rendererFactory,
    ) {
        if (!preFlight.isFilamentSupported || forceFallback || trimmedToFallback) {
            null to false
        } else {
            try {
                prepareHostEnginesForLaunch?.invoke(deviceTier, memoryBudgetProfile)
                val created = if (rendererFactory != null) {
                    rendererFactory(context, preFlight)
                } else {
                    OfflineBuildStudioRenderer(
                        context = context,
                        deviceTier = deviceTier,
                        memoryBudgetProfile = memoryBudgetProfile,
                        assetCacheManager = assetCacheManager,
                        localAssetStore = localAssetStore,
                        gridKey = gridKey,
                        requestedFilamentApi = preFlight.activeFilamentApi,
                        filamentApiPreference = filamentApiPreference,
                        settings = renderSettings,
                        session = session,
                        projectBaseMaterialProvider = projectBaseMaterialProvider ?: { null },
                        projectMeshBytesProvider = projectMeshBytesProvider ?: { null },
                        projectSculptBytesProvider = projectSculptBytesProvider ?: { null },
                        assetResolver = assetResolver,
                    )
                }
                created to false
            } catch (_: Throwable) {
                null to true
            }
        }
    }
    val activeRenderer = rendererHolder.first

    DisposableEffect(activeRenderer) {
        onDispose {
            activeRenderer?.destroy()
        }
    }

    DisposableEffect(activeRenderer, registerAsActiveEngine, unregisterAsActiveEngine) {
        val register = registerAsActiveEngine
        val unregister = unregisterAsActiveEngine
        if (activeRenderer != null && register != null) {
            register(activeRenderer)
        }
        onDispose {
            if (activeRenderer != null && unregister != null) {
                unregister(activeRenderer)
            }
        }
    }

    val currentRenderer by rememberUpdatedState(activeRenderer)
    val isRegisteredWithHost by rememberUpdatedState(registerAsActiveEngine != null)
    LaunchedEffect(trimEventFlow) {
        val events = trimEventFlow ?: return@LaunchedEffect
        events.drop(1).collect { event ->
            handleBuildStudioTrimEvent(
                tier = event.tier,
                onNormalTrim = { tier ->
                    if (!isRegisteredWithHost) {
                        currentRenderer?.trimMemory(tier)
                    }
                },
                onAggressiveTrim = {
                    currentRenderer?.destroy()
                    trimmedToFallback = true
                },
            )
        }
    }

    DisposableEffect(lifecycleOwner, activeRenderer, paused) {
        activeRenderer?.setPaused(paused)
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE,
                Lifecycle.Event.ON_STOP,
                -> activeRenderer?.setPaused(true)

                Lifecycle.Event.ON_RESUME -> activeRenderer?.setPaused(paused)

                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(activeRenderer, deviceTier) {
        activeRenderer?.applyDeviceTier(deviceTier)
    }
    LaunchedEffect(activeRenderer, renderSettings) {
        activeRenderer?.updateSettings(renderSettings)
    }
    LaunchedEffect(activeRenderer, cameraState) {
        activeRenderer?.updateCamera(cameraState)
    }
    LaunchedEffect(activeRenderer, lightingPreset) {
        activeRenderer?.setLightingPreset(lightingPreset)
    }
    LaunchedEffect(activeRenderer, gizmoConfig) {
        activeRenderer?.configureGizmo(gizmoConfig)
    }
    LaunchedEffect(activeRenderer, gizmoCallbacks) {
        activeRenderer?.setGizmoCallbacks(gizmoCallbacks)
    }
    var lastClearedProjectAssetsVersion by remember(assetResolver, session) { mutableIntStateOf(0) }
    LaunchedEffect(activeRenderer, sceneGeometryVersion, projectAssetsVersion) {
        if (projectAssetsVersion > 0 && lastClearedProjectAssetsVersion != projectAssetsVersion) {
            lastClearedProjectAssetsVersion = projectAssetsVersion
            assetResolver?.clearAll()
            session.clearCaches()
        }
        activeRenderer?.markSceneGeometryDirty()
    }
    LaunchedEffect(activeRenderer, sceneTransformVersion) {
        if (sceneTransformVersion > 0) {
            activeRenderer?.markSceneTransformsDirty()
        }
    }

    val currentCamera by rememberUpdatedState(cameraState)
    val currentOnCameraChange by rememberUpdatedState(onCameraChange)
    val currentOnPickHit by rememberUpdatedState(onPickHit)
    val currentBoxSelectEnabled by rememberUpdatedState(boxSelectEnabled)
    val currentOnMarqueeSelect by rememberUpdatedState(onMarqueeSelect)
    val currentOnGroundTap by rememberUpdatedState(onGroundTap)
    val currentMarqueeFilter by rememberUpdatedState(marqueeCandidateFilter)
    var marqueeRect by remember { mutableStateOf<app.linkpoint.viewer.world.shared.MarqueeSelectionRect?>(null) }
    LaunchedEffect(boxSelectEnabled) {
        if (!boxSelectEnabled) {
            marqueeRect = null
        }
    }

    Box(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .testTag("offline_build_studio_viewport"),
    ) {
        if (activeRenderer == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("offline_build_studio_fallback"),
            ) {
                fallbackContent()
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .semantics { contentDescription = viewportContentDescription }
                    .linkpointDpadCapture(
                        onCapturedKeyEvent = { event ->
                            if (event.type != KeyEventType.KeyDown) {
                                false
                            } else {
                                when (event.key) {
                                    Key.DirectionLeft -> {
                                        currentOnCameraChange(currentCamera.orbit(-24f, 0f))
                                        true
                                    }

                                    Key.DirectionRight -> {
                                        currentOnCameraChange(currentCamera.orbit(24f, 0f))
                                        true
                                    }

                                    Key.DirectionUp -> {
                                        currentOnCameraChange(currentCamera.orbit(0f, -24f))
                                        true
                                    }

                                    Key.DirectionDown -> {
                                        currentOnCameraChange(currentCamera.orbit(0f, 24f))
                                        true
                                    }

                                    Key.Plus, Key.Equals -> {
                                        currentOnCameraChange(currentCamera.zoom(1.1f))
                                        true
                                    }

                                    Key.Minus -> {
                                        currentOnCameraChange(currentCamera.zoom(0.9f))
                                        true
                                    }

                                    else -> false
                                }
                            }
                        },
                    )
                    .pointerInput(activeRenderer) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val toolType = when (down.type) {
                                PointerType.Stylus -> MotionEvent.TOOL_TYPE_STYLUS
                                PointerType.Mouse -> MotionEvent.TOOL_TYPE_MOUSE
                                else -> MotionEvent.TOOL_TYPE_FINGER
                            }
                            if (activeRenderer.onGizmoGrabDown(down.position.x, down.position.y, toolType)) {
                                down.consume()
                                var lastPos = down.position
                                var cancelled = false
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id }
                                    if (change == null) {
                                        cancelled = true
                                        break
                                    }
                                    lastPos = change.position
                                    if (!change.pressed) {
                                        change.consume()
                                        break
                                    }
                                    activeRenderer.onGizmoGrabMove(lastPos.x, lastPos.y)
                                    change.consume()
                                }
                                if (cancelled) {
                                    activeRenderer.onGizmoGrabCancel()
                                } else {
                                    activeRenderer.onGizmoGrabUp(lastPos.x, lastPos.y)
                                }
                                return@awaitEachGesture
                            }

                            val startPos = down.position
                            var totalTravelPx = 0f
                            var multiTouchSeen = false
                            var marqueeDragging = false
                            var lastCentroid = startPos
                            while (true) {
                                val event = awaitPointerEvent()
                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.isEmpty()) break
                                if (pressed.size >= 2) {
                                    multiTouchSeen = true
                                    if (marqueeDragging) {
                                        marqueeDragging = false
                                        marqueeRect = null
                                    }
                                    val pan = event.calculatePan()
                                    val zoom = event.calculateZoom()
                                    val next = currentCamera.pan(pan.x, pan.y).zoom(zoom)
                                    currentOnCameraChange(next)
                                    event.changes.forEach { it.consume() }
                                } else if (!multiTouchSeen) {
                                    val centroid = event.calculateCentroid(useCurrent = true)
                                    lastCentroid = centroid
                                    val pan = event.calculatePan()
                                    val stepDist = hypot(pan.x, pan.y)
                                    totalTravelPx += stepDist
                                    val pastSlop = totalTravelPx > TAP_SLOP_PX ||
                                        hypot(centroid.x - startPos.x, centroid.y - startPos.y) > TAP_SLOP_PX
                                    if (pastSlop) {
                                        if (currentBoxSelectEnabled) {
                                            marqueeDragging = true
                                            marqueeRect = app.linkpoint.viewer.world.shared.MarqueeSelectionRect(
                                                startX = startPos.x,
                                                startY = startPos.y,
                                                endX = centroid.x,
                                                endY = centroid.y,
                                            )
                                        } else {
                                            if (marqueeDragging) {
                                                marqueeDragging = false
                                                marqueeRect = null
                                            }
                                            currentOnCameraChange(currentCamera.orbit(pan.x, pan.y))
                                        }
                                        event.changes.forEach { it.consume() }
                                    }
                                }
                            }
                            if (marqueeDragging && !multiTouchSeen) {
                                val committedRect = app.linkpoint.viewer.world.shared.MarqueeSelectionRect(
                                    startX = startPos.x,
                                    startY = startPos.y,
                                    endX = lastCentroid.x,
                                    endY = lastCentroid.y,
                                )
                                marqueeRect = null
                                val ids = activeRenderer.selectInMarqueePixels(
                                    rect = committedRect,
                                    candidateFilter = currentMarqueeFilter,
                                )
                                currentOnMarqueeSelect(ids)
                            } else if (!multiTouchSeen && totalTravelPx <= TAP_SLOP_PX) {
                                val hit = activeRenderer.pickAtPixels(startPos.x, startPos.y)
                                if (hit != null) {
                                    currentOnPickHit(hit)
                                } else {
                                    val groundHandler = currentOnGroundTap
                                    val groundPt = if (groundHandler != null) {
                                        activeRenderer.pickGroundPlaneAtPixels(startPos.x, startPos.y)
                                    } else {
                                        null
                                    }
                                    if (groundPt != null && groundHandler != null) {
                                        groundHandler(groundPt)
                                    } else {
                                        currentOnPickHit(null)
                                    }
                                }
                            }
                        }
                    }
                    .testTag("offline_build_studio_3d_surface"),
            ) {
                key(activeRenderer) {
                    AndroidView(
                        factory = { ctx -> SurfaceView(ctx) },
                        update = { view -> activeRenderer.attach(view) },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            BuildMarqueeOverlay(
                marqueeRect = marqueeRect,
                boxSelectEnabled = boxSelectEnabled,
                copySelectionEnabled = copySelectionEnabled,
                selectedCount = selectedCount,
                modifier = Modifier.fillMaxSize(),
            )

            ViewportGizmoOverlay(
                stateFlow = activeRenderer.gizmoState,
                visible = true,
                onModeChange = onGizmoModeChange,
                onCoordFrameToggle = onGizmoCoordFrameToggle,
                onSnapToggle = onGizmoSnapToggle,
                onMeasureReset = onMeasureReset,
                onMeasureSwapPins = onMeasureSwapPins,
                onMeasureAvatarSilhouetteToggle = onMeasureAvatarSilhouetteToggle,
                onMeasureAvatarHeightCycle = onMeasureAvatarHeightCycle,
                safeDrawingInsets = WindowInsets(0, 0, 0, 0),
                topHudClearance = 8.dp,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

private const val TAP_SLOP_PX = 14f

private fun buildStudioLightingPresetLabelRes(preset: DressingRoomLightingPreset): Int = when (preset) {
    DressingRoomLightingPreset.SOFT_STUDIO -> R.string.offline_dressing_room_light_soft_studio
    DressingRoomLightingPreset.WARM_PORTRAIT -> R.string.offline_dressing_room_light_warm_portrait
    DressingRoomLightingPreset.RIM_DRAMA -> R.string.offline_dressing_room_light_rim_drama
    DressingRoomLightingPreset.NEUTRAL_DAYLIGHT -> R.string.offline_dressing_room_light_neutral_daylight
}

@Composable
internal fun OfflineBuildViewportControlBar(
    hasSelection: Boolean,
    lightingPreset: DressingRoomLightingPreset,
    is2DMode: Boolean,
    onResetCamera: () -> Unit,
    onFocusSelection: () -> Unit,
    onSelectLightingPreset: (DressingRoomLightingPreset) -> Unit,
    onToggle2DMode: () -> Unit,
    editLinkedEnabled: Boolean = false,
    multiSelectEnabled: Boolean = false,
    onToggleEditLinked: ((Boolean) -> Unit)? = null,
    onToggleMultiSelect: ((Boolean) -> Unit)? = null,
    canInspectInAr: Boolean = false,
    onInspectInAr: (() -> Unit)? = null,
) {
    var lightingMenuExpanded by remember { mutableStateOf(false) }
    val resetCd = stringResource(R.string.offline_build_studio_viewport_reset_cd)
    val focusCd = stringResource(R.string.offline_build_studio_viewport_focus_cd)
    val lightingCd = stringResource(R.string.offline_build_studio_viewport_lighting_cd)
    val inspectArCd = stringResource(R.string.ar_inspector_launch_build_studio_cd)
    val toggleModeCd = stringResource(
        if (is2DMode) {
            R.string.offline_build_studio_viewport_mode_3d_cd
        } else {
            R.string.offline_build_studio_viewport_mode_2d_cd
        },
    )

    LinkpointHorizontalScrollStrip(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("offline_build_viewport_controls"),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ThemedChip(
            label = stringResource(R.string.offline_build_studio_viewport_reset),
            icon = LinkpointIcons.Action.Refresh,
            selected = false,
            onClick = onResetCamera,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .semantics { contentDescription = resetCd }
                .testTag("offline_build_viewport_reset_camera"),
        )
        ThemedChip(
            label = stringResource(R.string.offline_build_studio_viewport_focus),
            icon = LinkpointIcons.World.TargetCrosshair,
            selected = false,
            enabled = hasSelection,
            onClick = onFocusSelection,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .semantics { contentDescription = focusCd }
                .testTag("offline_build_viewport_focus_selection"),
        )
        Box {
            ThemedChip(
                label = stringResource(buildStudioLightingPresetLabelRes(lightingPreset)),
                icon = LinkpointIcons.World.EnvironmentSun,
                selected = lightingMenuExpanded,
                onClick = { lightingMenuExpanded = true },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics { contentDescription = lightingCd }
                    .testTag("offline_build_viewport_lighting_preset"),
            )
            ThemedDropdownMenu(
                expanded = lightingMenuExpanded,
                onDismissRequest = { lightingMenuExpanded = false },
            ) {
                DressingRoomLightingPreset.entries.forEach { preset ->
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(buildStudioLightingPresetLabelRes(preset))) },
                        onClick = {
                            onSelectLightingPreset(preset)
                            lightingMenuExpanded = false
                        },
                        modifier = Modifier.testTag("offline_build_viewport_lighting_${preset.name.lowercase()}"),
                    )
                }
            }
        }
        ThemedChip(
            label = stringResource(
                if (is2DMode) {
                    R.string.offline_build_studio_viewport_mode_2d
                } else {
                    R.string.offline_build_studio_viewport_mode_3d
                },
            ),
            icon = LinkpointIcons.Layout.Layers,
            selected = !is2DMode,
            onClick = onToggle2DMode,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .semantics { contentDescription = toggleModeCd }
                .testTag("offline_build_viewport_toggle_mode"),
        )
        if (onToggleEditLinked != null) {
            ThemedChip(
                label = stringResource(R.string.world_build_studio_edit_linked),
                icon = LinkpointIcons.Action.LinkSlurl,
                checked = editLinkedEnabled,
                onClick = { onToggleEditLinked(!editLinkedEnabled) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offline_build_edit_linked_toggle"),
            )
        }
        if (onToggleMultiSelect != null) {
            ThemedChip(
                label = stringResource(R.string.world_build_studio_multi_select),
                icon = LinkpointIcons.Action.SelectChecked,
                checked = multiSelectEnabled,
                onClick = { onToggleMultiSelect(!multiSelectEnabled) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offline_build_multi_select_toggle"),
            )
        }
        if (onInspectInAr != null) {
            ThemedChip(
                label = stringResource(R.string.ar_inspector_launch_build_studio),
                icon = LinkpointIcons.Media.Camera,
                selected = false,
                enabled = canInspectInAr,
                onClick = onInspectInAr,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics { contentDescription = inspectArCd }
                    .testTag("offline_build_viewport_inspect_ar"),
            )
        }
    }
}
