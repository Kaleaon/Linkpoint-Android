package app.linkpoint.viewer.ui

import android.view.MotionEvent
import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.scene.PickHit
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.ui.components.linkpointFocusable
import app.linkpoint.viewer.world.BuildStudioCameraState
import app.linkpoint.viewer.world.DressingRoomLightingPreset
import app.linkpoint.viewer.world.OfflineBuildStudioRenderer
import app.linkpoint.viewer.world.OfflineBuildStudioSession
import app.linkpoint.viewer.world.evaluateBuildStudioPreFlight
import app.linkpoint.viewer.world.shared.GizmoMode
import app.linkpoint.viewer.world.shared.ViewportGizmoCallbacks
import app.linkpoint.viewer.world.shared.ViewportGizmoConfig
import kotlin.math.hypot

/**
 * Strictly offline Compose viewport hosting [OfflineBuildStudioRenderer] and [ViewportGizmoOverlay].
 *
 * Evaluates [evaluateBuildStudioPreFlight] before touching native Filament JNI, releases all
 * Filament handles deterministically via [DisposableEffect], pauses the `Choreographer` loop when
 * hidden/backgrounded, and delegates unsupported GPU/fallback states to [fallbackContent].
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
    assetCacheManager: AssetCacheManager? = null,
    gridKey: String = GridCacheKey.DEFAULT,
    lightingPreset: DressingRoomLightingPreset = DressingRoomLightingPreset.SOFT_STUDIO,
    sceneGeometryVersion: Int = 0,
    sceneTransformVersion: Int = 0,
    paused: Boolean = false,
    forceFallback: Boolean = false,
    fallbackContent: @Composable () -> Unit = {},
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val preFlight = remember(context) { evaluateBuildStudioPreFlight(context) }

    val rendererHolder = remember(
        session,
        deviceTier,
        memoryBudgetProfile,
        assetCacheManager,
        gridKey,
        preFlight.isFilamentSupported,
        forceFallback,
    ) {
        if (!preFlight.isFilamentSupported || forceFallback) {
            null to false
        } else {
            try {
                val created = OfflineBuildStudioRenderer(
                    context = context,
                    deviceTier = deviceTier,
                    memoryBudgetProfile = memoryBudgetProfile,
                    assetCacheManager = assetCacheManager,
                    gridKey = gridKey,
                    requestedFilamentApi = preFlight.activeFilamentApi,
                    session = session,
                )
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
    LaunchedEffect(activeRenderer, sceneGeometryVersion) {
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
                    .linkpointFocusable()
                    .onKeyEvent { event ->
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
                    }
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
                            while (true) {
                                val event = awaitPointerEvent()
                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.isEmpty()) break
                                if (pressed.size >= 2) {
                                    multiTouchSeen = true
                                    val pan = event.calculatePan()
                                    val zoom = event.calculateZoom()
                                    val next = currentCamera.pan(pan.x, pan.y).zoom(zoom)
                                    currentOnCameraChange(next)
                                    event.changes.forEach { it.consume() }
                                } else if (!multiTouchSeen) {
                                    val centroid = event.calculateCentroid(useCurrent = true)
                                    val pan = event.calculatePan()
                                    val stepDist = hypot(pan.x, pan.y)
                                    totalTravelPx += stepDist
                                    if (totalTravelPx > TAP_SLOP_PX) {
                                        currentOnCameraChange(currentCamera.orbit(pan.x, pan.y))
                                        event.changes.forEach { it.consume() }
                                    } else if (hypot(centroid.x - startPos.x, centroid.y - startPos.y) > TAP_SLOP_PX) {
                                        currentOnCameraChange(currentCamera.orbit(pan.x, pan.y))
                                        event.changes.forEach { it.consume() }
                                    }
                                }
                            }
                            if (!multiTouchSeen && totalTravelPx <= TAP_SLOP_PX) {
                                currentOnPickHit(activeRenderer.pickAtPixels(startPos.x, startPos.y))
                            }
                        }
                    }
                    .testTag("offline_build_studio_3d_surface"),
            ) {
                AndroidView(
                    factory = { ctx -> SurfaceView(ctx) },
                    update = { view -> activeRenderer.attach(view) },
                    modifier = Modifier.fillMaxSize(),
                )
            }

            ViewportGizmoOverlay(
                stateFlow = activeRenderer.gizmoState,
                visible = true,
                onModeChange = onGizmoModeChange,
                onCoordFrameToggle = onGizmoCoordFrameToggle,
                onSnapToggle = onGizmoSnapToggle,
                safeDrawingInsets = WindowInsets(0, 0, 0, 0),
                topHudClearance = 8.dp,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

private const val TAP_SLOP_PX = 14f
