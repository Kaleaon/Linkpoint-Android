package app.linkpoint.viewer.ui

import android.content.Context
import android.view.MotionEvent
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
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
import app.linkpoint.core.scene.EditableStudioMesh
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SubObjectEditMode
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedViewportOverlay
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.world.BuildStudioAsyncAssetResolver
import app.linkpoint.viewer.world.BuildStudioCameraState
import app.linkpoint.viewer.world.BuildStudioPreFlightDecision
import app.linkpoint.viewer.world.BuildStudioViewportRenderer
import app.linkpoint.viewer.world.DressingRoomLightingPreset
import app.linkpoint.viewer.world.FilamentGraphicsApi
import app.linkpoint.viewer.world.OfflineBuildStudioRenderer
import app.linkpoint.viewer.world.OfflineBuildStudioSession
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.RenderMemoryTrimmable
import app.linkpoint.viewer.world.StudioRenderSettings
import app.linkpoint.viewer.world.evaluateBuildStudioPreFlight
import app.linkpoint.viewer.world.shared.GizmoMode
import app.linkpoint.viewer.world.shared.ProjectedSubObjectOverlay
import app.linkpoint.viewer.world.shared.ViewportGizmoCallbacks
import app.linkpoint.viewer.world.shared.ViewportGizmoConfig
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import java.util.UUID
import kotlin.math.hypot

fun handleBuildStudioTrimEvent(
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
fun OfflineBuildStudioViewport(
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
    selectBySurrounding: Boolean = false,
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
    editableMeshProvider: ((Long) -> EditableStudioMesh?)? = null,
    assetResolver: BuildStudioAsyncAssetResolver? = null,
    lightingPreset: DressingRoomLightingPreset = DressingRoomLightingPreset.SOFT_STUDIO,
    sceneGeometryVersion: Int = 0,
    sceneTransformVersion: Int = 0,
    projectAssetsVersion: Int = 0,
    arrayGhostPreview: app.linkpoint.core.scene.ProceduralArrayGhostPreview? = null,
    sitTargetGhostPreview: app.linkpoint.core.scene.SitTargetGhostPreview? = null,
    particlePreviewOverride: app.linkpoint.core.scene.ParticlePreviewOverride? = null,
    editedMeshRevision: Long = 0L,
    lastEditedMeshLocalId: Long? = null,
    subObjectEditLocalId: Long? = null,
    subObjectEditMode: SubObjectEditMode = SubObjectEditMode.VERTEX,
    selectedSubObjectIds: Set<Int> = emptySet(),
    onSubObjectPick: (Int?) -> Unit = {},
    paused: Boolean = false,
    forceFallback: Boolean = false,
    onFallbackActivated: () -> Unit = {},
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
    val uiDensity = LocalDensity.current.density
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
        editableMeshProvider,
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
                        editableMeshProvider = editableMeshProvider ?: { null },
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
    val rendererInitFailed = rendererHolder.second
    val currentOnFallbackActivated by rememberUpdatedState(onFallbackActivated)

    LaunchedEffect(rendererInitFailed, forceFallback) {
        if (rendererInitFailed && !forceFallback) {
            currentOnFallbackActivated()
        }
    }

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
                    currentOnFallbackActivated()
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

    LaunchedEffect(activeRenderer, deviceTier) { activeRenderer?.applyDeviceTier(deviceTier) }
    LaunchedEffect(activeRenderer, renderSettings) { activeRenderer?.updateSettings(renderSettings) }
    LaunchedEffect(activeRenderer, cameraState) { activeRenderer?.updateCamera(cameraState) }
    LaunchedEffect(activeRenderer, lightingPreset) {
        activeRenderer?.setLightingPreset(lightingPreset)
    }
    LaunchedEffect(activeRenderer, gizmoConfig) {
        activeRenderer?.configureGizmo(gizmoConfig)
    }
    LaunchedEffect(activeRenderer, gizmoCallbacks) {
        activeRenderer?.setGizmoCallbacks(gizmoCallbacks)
    }
    // Route project asset reloads through invalidateGpuCaches instead of markSceneGeometryDirty
    // so stale GPU textures and prior miss records are flushed before scheduling a decode batch.
    SyncBuildStudioSceneAndAssetsEffect(
        activeRenderer = activeRenderer,
        assetResolver = assetResolver,
        session = session,
        sceneGeometryVersion = sceneGeometryVersion,
        projectAssetsVersion = projectAssetsVersion,
    )
    LaunchedEffect(activeRenderer, sceneTransformVersion) {
        if (sceneTransformVersion > 0) {
            activeRenderer?.markSceneTransformsDirty()
        }
    }
    SyncBuildStudioViewportPreviewEffects(
        activeRenderer = activeRenderer,
        arrayGhostPreview = arrayGhostPreview,
        sitTargetGhostPreview = sitTargetGhostPreview,
        particlePreviewOverride = particlePreviewOverride,
    )
    LaunchedEffect(activeRenderer, editedMeshRevision, lastEditedMeshLocalId) {
        if (editedMeshRevision > 0L) {
            val dirtyId = lastEditedMeshLocalId
            if (dirtyId != null) {
                activeRenderer?.markPrimGeometryDirty(dirtyId)
            } else {
                activeRenderer?.markSceneGeometryDirty()
            }
        }
    }
    LaunchedEffect(activeRenderer, subObjectEditLocalId, subObjectEditMode, selectedSubObjectIds, editedMeshRevision) {
        activeRenderer?.configureSubObjectOverlay(
            localId = subObjectEditLocalId,
            mode = subObjectEditMode,
            selectedIds = selectedSubObjectIds,
        )
    }

    val currentCamera by rememberUpdatedState(cameraState)
    val currentOnCameraChange by rememberUpdatedState(onCameraChange)
    val currentOnPickHit by rememberUpdatedState(onPickHit)
    val currentBoxSelectEnabled by rememberUpdatedState(boxSelectEnabled)
    val currentOnMarqueeSelect by rememberUpdatedState(onMarqueeSelect)
    val currentOnGroundTap by rememberUpdatedState(onGroundTap)
    val currentMarqueeFilter by rememberUpdatedState(marqueeCandidateFilter)
    val currentSelectBySurrounding by rememberUpdatedState(selectBySurrounding)
    val currentSubObjectEditLocalId by rememberUpdatedState(subObjectEditLocalId)
    val currentOnSubObjectPick by rememberUpdatedState(onSubObjectPick)
    val currentUiDensity by rememberUpdatedState(uiDensity)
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
                            handleOfflineBuildStudioViewportKeyEvent(
                                key = event.key,
                                type = event.type,
                                onOrbit = { dx, dy -> currentOnCameraChange(currentCamera.orbit(dx, dy)) },
                                onZoomIn = {
                                    currentOnCameraChange(currentCamera.zoom(OFFLINE_BUILD_STUDIO_ZOOM_IN_FACTOR))
                                },
                                onZoomOut = {
                                    currentOnCameraChange(currentCamera.zoom(OFFLINE_BUILD_STUDIO_ZOOM_OUT_FACTOR))
                                },
                            )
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
                                val startX = startPos.x
                                val startY = startPos.y
                                val committedRect = app.linkpoint.viewer.world.shared.MarqueeSelectionRect(startX, startY, lastCentroid.x, lastCentroid.y)
                                marqueeRect = null
                                val ids = activeRenderer.selectInMarqueePixels(
                                    rect = committedRect,
                                    candidateFilter = currentMarqueeFilter,
                                    selectBySurrounding = currentSelectBySurrounding,
                                )
                                currentOnMarqueeSelect(ids)
                            } else if (!multiTouchSeen && totalTravelPx <= TAP_SLOP_PX) {
                                if (currentSubObjectEditLocalId != null) {
                                    val pickedElement = activeRenderer.pickSubObjectAtPixels(
                                        xPx = startPos.x,
                                        yPx = startPos.y,
                                        density = currentUiDensity,
                                    )
                                    currentOnSubObjectPick(pickedElement)
                                } else {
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
                    }
                    .testTag("offline_build_studio_3d_surface"),
            ) {
                key(activeRenderer) {
                    // Use TextureView so the 3D viewport honors rounded card clips and compact vertical scroll
                    // without SurfaceView corner bleed or header punch-through (see DialogCameraPreview).
                    AndroidView(
                        factory = { ctx -> TextureView(ctx) },
                        update = { view -> activeRenderer.attach(view) },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            SubObjectMeshOverlay(
                stateFlow = activeRenderer.subObjectOverlayState,
                modifier = Modifier.fillMaxSize(),
            )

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

            val look = LocalLinkpointLook.current
            val densityTokens = look.densityTokens
            ThemedViewportOverlay(
                shape = look.panelShape,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(densityTokens.compactSpacing)
                    .testTag("offline_build_studio_zoom_controls"),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
                ) {
                    ThemedIconButton(
                        onClick = {
                            currentOnCameraChange(currentCamera.zoom(OFFLINE_BUILD_STUDIO_ZOOM_IN_FACTOR))
                        },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("offline_build_studio_zoom_in"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Add,
                            contentDescription = viewerStringResource(
                                "offline_dressing_room_zoom_in_cd",
                                "Zoom in camera",
                            ),
                        )
                    }
                    ThemedIconButton(
                        onClick = {
                            currentOnCameraChange(currentCamera.zoom(OFFLINE_BUILD_STUDIO_ZOOM_OUT_FACTOR))
                        },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("offline_build_studio_zoom_out"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Decrease,
                            contentDescription = viewerStringResource(
                                "offline_dressing_room_zoom_out_cd",
                                "Zoom out camera",
                            ),
                        )
                    }
                }
            }
        }
    }
}

internal fun handleOfflineBuildStudioViewportKeyEvent(
    key: Key,
    type: KeyEventType,
    onOrbit: (dx: Float, dy: Float) -> Unit,
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
): Boolean {
    if (type != KeyEventType.KeyDown) return false
    when (classifyKeypadZoomKey(key, type)) {
        KeypadZoomAction.ZOOM_IN -> {
            onZoomIn()
            return true
        }

        KeypadZoomAction.ZOOM_OUT -> {
            onZoomOut()
            return true
        }

        null -> Unit
    }
    return when (key) {
        Key.DirectionLeft -> {
            onOrbit(-OFFLINE_BUILD_STUDIO_ORBIT_STEP_PX, 0f)
            true
        }

        Key.DirectionRight -> {
            onOrbit(OFFLINE_BUILD_STUDIO_ORBIT_STEP_PX, 0f)
            true
        }

        Key.DirectionUp -> {
            onOrbit(0f, -OFFLINE_BUILD_STUDIO_ORBIT_STEP_PX)
            true
        }

        Key.DirectionDown -> {
            onOrbit(0f, OFFLINE_BUILD_STUDIO_ORBIT_STEP_PX)
            true
        }

        else -> false
    }
}

private const val OFFLINE_BUILD_STUDIO_ORBIT_STEP_PX = 24f
private const val OFFLINE_BUILD_STUDIO_ZOOM_IN_FACTOR = 1.1f
private const val OFFLINE_BUILD_STUDIO_ZOOM_OUT_FACTOR = 0.9f
private const val TAP_SLOP_PX = 14f

@Composable
private fun SubObjectMeshOverlay(
    stateFlow: StateFlow<ProjectedSubObjectOverlay>,
    modifier: Modifier = Modifier,
) {
    val overlay by stateFlow.collectAsStateWithLifecycle()
    if (!overlay.isActive) return
    val colorScheme = androidx.compose.material3.MaterialTheme.colorScheme
    val wireColor = colorScheme.primary.copy(alpha = 0.67f)
    val selectedEdgeColor = colorScheme.tertiary
    val selectedTriColor = colorScheme.tertiary.copy(alpha = 0.33f)
    val vertexColor = colorScheme.surface
    val vertexStrokeColor = colorScheme.primary
    val selectedVertexColor = colorScheme.tertiary

    Canvas(
        modifier = modifier.testTag("offline_build_sub_object_overlay"),
    ) {
        val density = this.density
        if (overlay.mode == SubObjectEditMode.TRIANGLE) {
            for (tri in overlay.triangles) {
                if (!tri.selected) continue
                val path = Path().apply {
                    moveTo(tri.ax, tri.ay)
                    lineTo(tri.bx, tri.by)
                    lineTo(tri.cx, tri.cy)
                    close()
                }
                drawPath(path = path, color = selectedTriColor, style = Fill)
            }
        }
        val baseStroke = 1.25f * density
        val selectedStroke = 3f * density
        for (edge in overlay.edges) {
            drawLine(
                color = if (edge.selected) selectedEdgeColor else wireColor,
                start = Offset(edge.x1, edge.y1),
                end = Offset(edge.x2, edge.y2),
                strokeWidth = if (edge.selected) selectedStroke else baseStroke,
            )
        }
        val showAllVertices = overlay.mode == SubObjectEditMode.VERTEX
        val baseRadius = 3.5f * density
        val selectedRadius = 6.5f * density
        for (v in overlay.vertices) {
            if (!showAllVertices && !v.selected) continue
            val center = Offset(v.screenX, v.screenY)
            if (v.selected) {
                drawCircle(
                    color = vertexStrokeColor,
                    radius = selectedRadius + 1.5f * density,
                    center = center,
                )
                drawCircle(
                    color = selectedVertexColor,
                    radius = selectedRadius,
                    center = center,
                )
            } else {
                drawCircle(
                    color = vertexStrokeColor,
                    radius = baseRadius + 1f * density,
                    center = center,
                )
                drawCircle(
                    color = vertexColor,
                    radius = baseRadius,
                    center = center,
                )
            }
        }
    }
}

@Composable
private fun SyncBuildStudioSceneAndAssetsEffect(
    activeRenderer: BuildStudioViewportRenderer?,
    assetResolver: BuildStudioAsyncAssetResolver?,
    session: OfflineBuildStudioSession,
    sceneGeometryVersion: Int,
    projectAssetsVersion: Int,
) {
    var lastClearedProjectAssetsVersion by remember(assetResolver, session) { mutableIntStateOf(0) }
    LaunchedEffect(activeRenderer, sceneGeometryVersion, projectAssetsVersion) {
        val projectAssetsChanged = projectAssetsVersion > 0 && lastClearedProjectAssetsVersion != projectAssetsVersion
        if (projectAssetsChanged) {
            lastClearedProjectAssetsVersion = projectAssetsVersion
            assetResolver?.clearAll()
            session.clearCaches()
            activeRenderer?.invalidateGpuCaches(
                flushTextures = true,
                flushGeometry = true,
                flushMedia = false,
            )
        } else {
            activeRenderer?.markSceneGeometryDirty()
        }
    }
}

@Composable
private fun SyncBuildStudioViewportPreviewEffects(
    activeRenderer: BuildStudioViewportRenderer?,
    arrayGhostPreview: app.linkpoint.core.scene.ProceduralArrayGhostPreview?,
    sitTargetGhostPreview: app.linkpoint.core.scene.SitTargetGhostPreview?,
    particlePreviewOverride: app.linkpoint.core.scene.ParticlePreviewOverride?,
) {
    LaunchedEffect(activeRenderer, arrayGhostPreview) {
        activeRenderer?.setArrayGhostPreview(arrayGhostPreview)
    }
    LaunchedEffect(activeRenderer, sitTargetGhostPreview) {
        activeRenderer?.setSitTargetGhostPreview(sitTargetGhostPreview)
    }
    LaunchedEffect(activeRenderer, particlePreviewOverride) {
        activeRenderer?.setParticlePreviewOverride(particlePreviewOverride)
    }
    DisposableEffect(activeRenderer) {
        onDispose {
            activeRenderer?.setArrayGhostPreview(null)
            activeRenderer?.setSitTargetGhostPreview(null)
            activeRenderer?.setParticlePreviewOverride(null)
        }
    }
}
