package app.linkpoint.viewer.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.view.SurfaceView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedModalDialog
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.audioSelectable
import app.linkpoint.viewer.world.ArCoreAvailabilityProber
import app.linkpoint.viewer.world.ArCoreAvailabilityStatus
import app.linkpoint.viewer.world.ArCoreTrackingStatus
import app.linkpoint.viewer.world.ArSpatialFallbackReason
import app.linkpoint.viewer.world.ArSpatialInspectorReducer
import app.linkpoint.viewer.world.ArSpatialInspectorRenderer
import app.linkpoint.viewer.world.ArSpatialInspectorState
import app.linkpoint.viewer.world.ArSpatialInspectorSubject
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

private val ArInspectorBackdrop = Color(0xFF0C0E12)
private val ArInspectorGlassSurface = Color(0xCC1E2024)
private val ArInspectorGlassSurfaceHigh = Color(0xB3282A2E)
private val ArInspectorGlassSurfaceLowest = Color(0x990C0E12)
private val ArInspectorOutline = Color(0x663C494C)
private val ArInspectorPrimary = Color(0xFF8AEBFF)
private val ArInspectorPrimaryBorder = Color(0xFF22D3EE)
private val ArInspectorPrimaryFill = Color(0x3322D3EE)
private val ArInspectorOnSurface = Color(0xFFE2E2E7)
private val ArInspectorOnSurfaceVariant = Color(0xFFBBC9CD)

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
internal fun ArSpatialInspectorSheet(
    subject: ArSpatialInspectorSubject,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    memoryBudgetProfile: MemoryBudgetProfile = MemoryBudgetProfile.forDevice(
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
    availabilityProber: (suspend (Context) -> ArCoreAvailabilityStatus)? = null,
    initialPermissionGranted: Boolean? = null,
    enableNativeRenderer: Boolean = true,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var state by remember(subject) {
        mutableStateOf(ArSpatialInspectorReducer.initial(subject))
    }

    var cameraPermissionGranted by remember(context, initialPermissionGranted) {
        mutableStateOf(
            initialPermissionGranted ?: (
                context.checkSelfPermission(Manifest.permission.CAMERA) ==
                    PackageManager.PERMISSION_GRANTED
                ),
        )
    }
    var cameraPermissionRequested by remember(subject) { mutableStateOf(false) }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        cameraPermissionGranted = granted
        if (!granted) {
            state = ArSpatialInspectorReducer.onFallbackTo3DStudio(
                state = state,
                reason = ArSpatialFallbackReason.CAMERA_PERMISSION_DENIED,
            )
        }
    }

    // Non-blocking ARCore capability probe; never stalls dialog opening.
    LaunchedEffect(subject, context, cameraPermissionGranted, availabilityProber) {
        val status = if (availabilityProber != null) {
            availabilityProber(context)
        } else {
            ArCoreAvailabilityProber.probe(context)
        }
        when (status) {
            ArCoreAvailabilityStatus.SUPPORTED_INSTALLED -> {
                if (cameraPermissionGranted) {
                    state = ArSpatialInspectorReducer.onArModeReady(state)
                } else if (!cameraPermissionRequested) {
                    cameraPermissionRequested = true
                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                } else {
                    state = ArSpatialInspectorReducer.onFallbackTo3DStudio(
                        state = state,
                        reason = ArSpatialFallbackReason.CAMERA_PERMISSION_DENIED,
                    )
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

    val activeRenderer = remember(
        subject,
        deviceTier,
        memoryBudgetProfile,
        assetCacheManager,
        gridKey,
        preFlight,
        filamentApiPreference,
    ) {
        if (preFlight == null || !preFlight.isFilamentSupported) {
            null
        } else {
            runCatching {
                ArSpatialInspectorRenderer(
                    context = context,
                    subject = subject,
                    deviceTier = deviceTier,
                    memoryBudgetProfile = memoryBudgetProfile,
                    assetCacheManager = assetCacheManager,
                    gridKey = gridKey,
                    requestedFilamentApi = FilamentBackendApi.OPENGL_ES,
                    filamentApiPreference = filamentApiPreference,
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
    }

    DisposableEffect(activeRenderer) {
        onDispose {
            activeRenderer?.destroy()
        }
    }

    DisposableEffect(activeRenderer, registerAsActiveEngine, unregisterAsActiveEngine) {
        if (activeRenderer != null && registerAsActiveEngine != null) {
            registerAsActiveEngine(activeRenderer)
        }
        onDispose {
            if (activeRenderer != null && unregisterAsActiveEngine != null) {
                unregisterAsActiveEngine(activeRenderer)
            }
        }
    }

    val currentRenderer by rememberUpdatedState(activeRenderer)
    LaunchedEffect(trimEventFlow) {
        val events = trimEventFlow ?: return@LaunchedEffect
        events.drop(1).collect { event ->
            currentRenderer?.trimMemory(event.tier)
        }
    }

    DisposableEffect(lifecycleOwner, activeRenderer) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE,
                Lifecycle.Event.ON_STOP,
                -> activeRenderer?.setPaused(true)

                Lifecycle.Event.ON_RESUME -> activeRenderer?.setPaused(false)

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

    ThemedModalDialog(
        onDismissRequest = onDismiss,
        paneTitle = stringResource(R.string.ar_inspector_viewport_cd, subject.title),
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
        showSoftKeyBar = false,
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
            modifier = modifier,
        )
    }
}

@Composable
internal fun ArSpatialInspectorContent(
    subject: ArSpatialInspectorSubject,
    state: ArSpatialInspectorState,
    renderer: ArSpatialInspectorRenderer?,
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
) {
    val viewportCd = stringResource(R.string.ar_inspector_viewport_cd, subject.title)
    val dimX = LocaleFormatters.formatDecimal(subject.boundsSizeMeters.x, decimals = 2)
    val dimY = LocaleFormatters.formatDecimal(subject.boundsSizeMeters.y, decimals = 2)
    val dimZ = LocaleFormatters.formatDecimal(subject.boundsSizeMeters.z, decimals = 2)
    val subtitle = if (subject.landImpact != null) {
        stringResource(
            R.string.ar_inspector_dimensions_with_li_format,
            dimX,
            dimY,
            dimZ,
            subject.landImpact!!,
        )
    } else {
        stringResource(
            R.string.ar_inspector_dimensions_format,
            dimX,
            dimY,
            dimZ,
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ArInspectorBackdrop)
            .testTag("ar_spatial_inspector_sheet"),
    ) {
        // Full-bleed AR / 3D Studio Filament viewport
        Box(
            modifier = Modifier
                .fillMaxSize()
                .semantics { contentDescription = viewportCd }
                .pointerInput(state.isArMode) {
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
                                colors = listOf(Color(0xFF1F2733), ArInspectorBackdrop),
                            ),
                        )
                        .testTag("ar_spatial_inspector_fallback_canvas"),
                )
            }
        }

        // Height-aware overlay chrome layered over the full-bleed viewport
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
        ) {
            val isCompactHeight = maxHeight < 480.dp
            val horizontalChromePadding = if (isCompactHeight) 12.dp else 16.dp
            val dockMaxHeight = (maxHeight * 0.42f).coerceAtLeast(116.dp)

            Column(
                modifier = Modifier.fillMaxSize(),
            ) {
                // Top Header Slot: stacked pill bar + conditional status/fallback badge
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(
                            start = horizontalChromePadding,
                            end = horizontalChromePadding,
                            top = if (isCompactHeight) 6.dp else 12.dp,
                            bottom = if (isCompactHeight) 4.dp else 8.dp,
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(if (isCompactHeight) 4.dp else 8.dp),
                ) {
                    ArInspectorTopPill(
                        title = subject.title,
                        subtitle = subtitle,
                        onDismiss = onDismiss,
                        isCompactHeight = isCompactHeight,
                    )

                    val statusText = resolveInspectorStatusText(state)
                    if (statusText != null) {
                        Surface(
                            shape = CircleShape,
                            color = ArInspectorGlassSurface,
                            border = BorderStroke(1.dp, ArInspectorOutline),
                            modifier = Modifier.testTag(
                                if (state.isArMode) {
                                    "ar_spatial_inspector_ar_status_pill"
                                } else {
                                    "ar_spatial_inspector_fallback_badge"
                                },
                            ),
                        ) {
                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (state.isArMode) ArInspectorPrimary else ArInspectorOnSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(
                                    horizontal = 14.dp,
                                    vertical = if (isCompactHeight) 4.dp else 6.dp,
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
                    modifier = Modifier
                        .navigationBarsPadding()
                        .padding(
                            start = horizontalChromePadding,
                            end = horizontalChromePadding,
                            top = if (isCompactHeight) 4.dp else 8.dp,
                            bottom = if (isCompactHeight) 8.dp else 16.dp,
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
    isCompactHeight: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val closeCd = stringResource(R.string.ar_inspector_close_cd)
    val verticalPadding = if (isCompactHeight) 6.dp else 8.dp
    Surface(
        shape = CircleShape,
        color = ArInspectorGlassSurface,
        border = BorderStroke(1.dp, ArInspectorOutline),
        modifier = modifier
            .fillMaxWidth()
            .testTag("ar_spatial_inspector_top_pill"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 8.dp, top = verticalPadding, bottom = verticalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = ArInspectorOnSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("ar_spatial_inspector_title"),
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = ArInspectorOnSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("ar_spatial_inspector_subtitle"),
                )
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(ArInspectorGlassSurfaceHigh)
                    .semantics { contentDescription = closeCd }
                    .audioClickable(
                        sound = UiInteractionSound.DRAWER_CLOSE,
                        role = Role.Button,
                        onClick = onDismiss,
                    )
                    .testTag("ar_spatial_inspector_close_btn"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Close,
                    contentDescription = null,
                    tint = ArInspectorOnSurface,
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
    BoxWithConstraints(
        modifier = modifier.padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        val useCompactRow = isCompactHeight || maxHeight < 120.dp
        if (useCompactRow) {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MetricCalloutPill(
                    text = stringResource(R.string.ar_inspector_metric_callout_format, dimX),
                    modifier = Modifier.testTag("ar_spatial_inspector_dim_x"),
                )
                MetricCalloutPill(
                    text = stringResource(R.string.ar_inspector_metric_callout_format, dimY),
                    modifier = Modifier.testTag("ar_spatial_inspector_dim_y"),
                )
                MetricCalloutPill(
                    text = stringResource(R.string.ar_inspector_metric_callout_format, dimZ),
                    modifier = Modifier.testTag("ar_spatial_inspector_dim_z"),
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
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 16.dp)
                            .size(width = 240.dp, height = 88.dp)
                            .border(
                                width = 1.5.dp,
                                color = ArInspectorPrimaryBorder.copy(alpha = 0.8f),
                                shape = CircleShape,
                            ),
                    )
                }
                // Width (X) at bottom center
                MetricCalloutPill(
                    text = stringResource(R.string.ar_inspector_metric_callout_format, dimX),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .testTag("ar_spatial_inspector_dim_x"),
                )
                // Depth (Y) at center right
                MetricCalloutPill(
                    text = stringResource(R.string.ar_inspector_metric_callout_format, dimY),
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .testTag("ar_spatial_inspector_dim_y"),
                )
                // Height (Z) at top left
                MetricCalloutPill(
                    text = stringResource(R.string.ar_inspector_metric_callout_format, dimZ),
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
) {
    Surface(
        shape = CircleShape,
        color = ArInspectorGlassSurface,
        border = BorderStroke(1.dp, ArInspectorOutline),
        modifier = modifier,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            color = ArInspectorPrimary,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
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
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = ArInspectorGlassSurface,
        border = BorderStroke(1.dp, ArInspectorOutline),
        modifier = modifier
            .fillMaxWidth()
            .testTag("ar_spatial_inspector_bottom_dock"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(if (isCompactHeight) 8.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(if (isCompactHeight) 6.dp else 10.dp),
        ) {
            // Row 1: Segmented Scale Toggle (AR mode only)
            if (state.isArMode) {
                val tabletopLabel = stringResource(
                    R.string.ar_inspector_scale_tabletop_format,
                    state.tabletopRatioBadge,
                )
                val tabletopCd = stringResource(
                    R.string.ar_inspector_scale_tabletop_cd,
                    state.tabletopRatioBadge,
                )
                val trueScaleLabel = stringResource(R.string.ar_inspector_scale_true)
                val trueScaleCd = stringResource(R.string.ar_inspector_scale_true_cd)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(CircleShape)
                        .background(ArInspectorGlassSurfaceLowest)
                        .border(1.dp, ArInspectorOutline.copy(alpha = 0.7f), CircleShape)
                        .padding(4.dp)
                        .selectableGroup()
                        .testTag("ar_spatial_inspector_scale_toggle"),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SegmentedScaleOption(
                        label = tabletopLabel,
                        contentDescriptionText = tabletopCd,
                        selected = state.scalePreset == ArSpatialScalePreset.TABLETOP,
                        onClick = { onSelectScalePreset(ArSpatialScalePreset.TABLETOP) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("ar_spatial_inspector_scale_tabletop"),
                    )
                    SegmentedScaleOption(
                        label = trueScaleLabel,
                        contentDescriptionText = trueScaleCd,
                        selected = state.scalePreset == ArSpatialScalePreset.TRUE_SCALE,
                        onClick = { onSelectScalePreset(ArSpatialScalePreset.TRUE_SCALE) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("ar_spatial_inspector_scale_true"),
                    )
                }
            }

            // Row 2: Compact LOD Selector (only for AssetInspection.Mesh uploads)
            if (subject.supportsLodSwitching) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp)
                        .testTag("ar_spatial_inspector_lod_row"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.ar_inspector_lod_label),
                        style = MaterialTheme.typography.labelMedium,
                        color = ArInspectorOnSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState())
                            .selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        for (lod in ArSpatialMeshLod.entries) {
                            val label = when (lod) {
                                ArSpatialMeshLod.HIGH -> stringResource(R.string.ar_inspector_lod_high)
                                ArSpatialMeshLod.MEDIUM -> stringResource(R.string.ar_inspector_lod_medium)
                                ArSpatialMeshLod.LOW -> stringResource(R.string.ar_inspector_lod_low)
                                ArSpatialMeshLod.LOWEST -> stringResource(R.string.ar_inspector_lod_lowest)
                            }
                            val lodCd = stringResource(R.string.ar_inspector_lod_option_cd, label)
                            val isSelected = state.selectedLod == lod
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .clip(CircleShape)
                                    .background(if (isSelected) ArInspectorPrimaryFill else Color.Transparent)
                                    .border(
                                        width = 1.dp,
                                        color = if (isSelected) ArInspectorPrimaryBorder else ArInspectorOutline,
                                        shape = CircleShape,
                                    )
                                    .semantics {
                                        contentDescription = lodCd
                                        selected = isSelected
                                    }
                                    .audioSelectable(
                                        selected = isSelected,
                                        role = Role.RadioButton,
                                        onClick = { onSelectLod(lod) },
                                    )
                                    .padding(horizontal = 12.dp)
                                    .testTag("ar_spatial_inspector_lod_${lod.name.lowercase()}"),
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isSelected) ArInspectorPrimary else ArInspectorOnSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }

            // Row 3: Action Buttons (48dp touch targets; hides AR surface controls in 3D fallback)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .testTag("ar_spatial_inspector_actions_row"),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.isArMode) {
                    InspectorDockActionPill(
                        label = stringResource(R.string.ar_inspector_action_live_light),
                        contentDescriptionText = stringResource(R.string.ar_inspector_action_live_light_cd),
                        icon = LinkpointIcons.World.EnvironmentSun,
                        active = state.liveLightMatchEnabled,
                        onClick = onToggleLiveLightMatch,
                        modifier = Modifier.testTag("ar_spatial_inspector_live_light_btn"),
                    )
                }
                InspectorDockActionPill(
                    label = stringResource(R.string.ar_inspector_action_bounds),
                    contentDescriptionText = stringResource(R.string.ar_inspector_action_bounds_cd),
                    icon = LinkpointIcons.Inventory.Object,
                    active = state.showBoundsOverlay,
                    onClick = onToggleBoundsOverlay,
                    modifier = Modifier.testTag("ar_spatial_inspector_bounds_btn"),
                )
                if (state.isArMode) {
                    InspectorDockActionPill(
                        label = stringResource(R.string.ar_inspector_action_reanchor),
                        contentDescriptionText = stringResource(R.string.ar_inspector_action_reanchor_cd),
                        icon = LinkpointIcons.World.TargetCrosshair,
                        active = false,
                        onClick = onReanchor,
                        modifier = Modifier.testTag("ar_spatial_inspector_reanchor_btn"),
                    )
                } else {
                    InspectorDockActionPill(
                        label = stringResource(R.string.ar_inspector_action_reset_view),
                        contentDescriptionText = stringResource(R.string.ar_inspector_action_reset_view_cd),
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
private fun SegmentedScaleOption(
    label: String,
    contentDescriptionText: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(CircleShape)
            .background(if (selected) ArInspectorPrimaryFill else Color.Transparent)
            .border(
                width = 1.dp,
                color = if (selected) ArInspectorPrimaryBorder else Color.Transparent,
                shape = CircleShape,
            )
            .semantics {
                contentDescription = contentDescriptionText
                this.selected = selected
            }
            .audioSelectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) ArInspectorPrimary else ArInspectorOnSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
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
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(CircleShape)
            .background(if (active) ArInspectorPrimaryFill else ArInspectorGlassSurfaceHigh)
            .border(
                width = 1.dp,
                color = if (active) ArInspectorPrimaryBorder else ArInspectorOutline,
                shape = CircleShape,
            )
            .semantics { contentDescription = contentDescriptionText }
            .audioClickable(
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (active) ArInspectorPrimary else ArInspectorOnSurface,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (active) ArInspectorPrimary else ArInspectorOnSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun resolveInspectorStatusText(state: ArSpatialInspectorState): String? {
    if (!state.isArMode) {
        return when (state.fallbackReason) {
            ArSpatialFallbackReason.CAMERA_PERMISSION_DENIED ->
                stringResource(R.string.ar_inspector_fallback_badge_camera_denied)

            ArSpatialFallbackReason.ARCORE_NEEDS_INSTALL ->
                stringResource(R.string.ar_inspector_fallback_badge_needs_install)

            ArSpatialFallbackReason.SESSION_ERROR ->
                stringResource(R.string.ar_inspector_fallback_badge_session_error)

            ArSpatialFallbackReason.ARCORE_UNSUPPORTED,
            null,
            -> stringResource(R.string.ar_inspector_fallback_badge_unsupported)
        }
    }
    return when (state.arTrackingStatus) {
        ArCoreTrackingStatus.ANCHORED -> stringResource(R.string.ar_inspector_status_anchored)

        ArCoreTrackingStatus.SURFACE_READY -> stringResource(R.string.ar_inspector_status_ready)

        ArCoreTrackingStatus.TRACKING_LOST -> stringResource(R.string.ar_inspector_status_tracking_lost)

        ArCoreTrackingStatus.SCANNING_SURFACES,
        ArCoreTrackingStatus.INITIALIZING,
        ArCoreTrackingStatus.INACTIVE,
        -> stringResource(R.string.ar_inspector_status_scanning)
    }
}
