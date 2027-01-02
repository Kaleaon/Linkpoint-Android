package app.linkpoint.viewer.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CameraSnapPreset
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.MovableReflowRowOrColumn
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.audioCustomAccessibilityAction
import app.linkpoint.viewer.ui.components.currentScaledControlLabelMaxLines
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.pipBoyTacticalPanelFrame
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.rememberMovableSlot
import app.linkpoint.viewer.ui.components.rememberPipBoyTacticalAccentColor
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.world.ViewportTouchController
import kotlin.math.abs
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

private val CAMERA_TRACKPAD_VEHICLE_ROW_MIN_WIDTH = 420.dp
private val CAMERA_TRACKPAD_STANDARD_ROW_MIN_WIDTH = 320.dp
private const val CAMERA_TRACKPAD_STACK_FONT_SCALE = 1.5f

private enum class CameraTrackpadLayoutMode {
    BOOK,
    TABLETOP,
    FLAT,
}

private data class CameraTrackpadLayoutTransitionKey(
    val mode: CameraTrackpadLayoutMode,
    val isRightPlacement: Boolean,
    val useRow: Boolean,
    val useSideControlsStrip: Boolean,
    val useCompactHeight: Boolean,
)

fun shouldUseRowForCameraTrackpadPane(
    maxWidth: Dp,
    vehicleCockpitActive: Boolean,
    effectiveFontScale: Float,
    foldablePaneWidthDp: Dp? = null,
): Boolean {
    val effectiveWidth = foldablePaneWidthDp?.takeIf { it.value.isFinite() && it > 0.dp }
        ?.coerceAtMost(maxWidth)
        ?: maxWidth
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale else 1.0f
    val minRowWidth = if (vehicleCockpitActive) {
        CAMERA_TRACKPAD_VEHICLE_ROW_MIN_WIDTH
    } else {
        CAMERA_TRACKPAD_STANDARD_ROW_MIN_WIDTH
    }
    return effectiveWidth >= minRowWidth && safeScale < CAMERA_TRACKPAD_STACK_FONT_SCALE
}

@Composable
fun CameraTrackpadPane(
    cameraRig: CameraRig,
    bodyYawRadiansProvider: () -> Float,
    showWornHuds: Boolean,
    worldKeyboardFocusActive: Boolean,
    driveState: TouchCockpitDriveState,
    driveCallbacks: TouchCockpitDriveCallbacks,
    driveInteractions: TouchCockpitDriveInteractions,
    modifier: Modifier = Modifier,
    compactHeight: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val performHaptic = rememberHapticPerformer()
    val isPipBoy = layout.navChrome == NavChrome.PIP_BOY
    val pipBoyTrackpadAccent = if (isPipBoy) {
        rememberPipBoyTacticalAccentColor(
            accentColor = cs.primary,
            surfaceBackground = cs.surfaceContainerLow,
            look = look,
        )
    } else {
        cs.primary
    }
    val trackpadCd = stringResource(FeatureWorldToolsR.string.world_touch_cockpit_trackpad_cd)
    val performUiAudio = rememberUiAudioPerformer()
    val orbitLeftLabel = stringResource(FeatureWorldToolsR.string.world_touch_cockpit_orbit_left)
    val orbitRightLabel = stringResource(FeatureWorldToolsR.string.world_touch_cockpit_orbit_right)
    val orbitUpLabel = stringResource(FeatureWorldToolsR.string.world_touch_cockpit_orbit_up)
    val orbitDownLabel = stringResource(FeatureWorldToolsR.string.world_touch_cockpit_orbit_down)
    val zoomInLabel = stringResource(FeatureWorldToolsR.string.world_touch_cockpit_zoom_in)
    val zoomOutLabel = stringResource(FeatureWorldToolsR.string.world_touch_cockpit_zoom_out)
    val resetCameraLabel = stringResource(FeatureWorldToolsR.string.world_touch_cockpit_preset_reset)

    val orbitLeft = { cameraRig.handleTouchDrag(deltaXPx = -TRACKPAD_KEY_ORBIT_STEP_PX, deltaYPx = 0f) }
    val orbitRight = { cameraRig.handleTouchDrag(deltaXPx = TRACKPAD_KEY_ORBIT_STEP_PX, deltaYPx = 0f) }
    val orbitUp = { cameraRig.handleTouchDrag(deltaXPx = 0f, deltaYPx = -TRACKPAD_KEY_ORBIT_STEP_PX) }
    val orbitDown = { cameraRig.handleTouchDrag(deltaXPx = 0f, deltaYPx = TRACKPAD_KEY_ORBIT_STEP_PX) }
    val zoomIn = { cameraRig.zoom(-TRACKPAD_ZOOM_STEP_METERS) }
    val zoomOut = { cameraRig.zoom(TRACKPAD_ZOOM_STEP_METERS) }
    val resetCamera = { cameraRig.resetToDefault(bodyYawRadiansProvider()) }

    val latestDriveCallbacks by rememberUpdatedState(driveCallbacks)
    LaunchedEffect(driveState.inputEnabled) {
        if (!driveState.inputEnabled) {
            latestDriveCallbacks.onTouchJoystickStateChange(TouchJoystickState.NEUTRAL)
            latestDriveCallbacks.onCancelVerticalStep()
            latestDriveCallbacks.onTouchFirePressedChange(false)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            latestDriveCallbacks.onTouchJoystickStateChange(TouchJoystickState.NEUTRAL)
            latestDriveCallbacks.onCancelVerticalStep()
            latestDriveCallbacks.onTouchFirePressedChange(false)
        }
    }

    val vehicleCaps = resolveVehicleCockpitCapabilities(
        isSeated = driveState.isSeated,
        scriptControls = driveState.scriptControls,
        preferStandardPad = driveState.vehicleCockpitState.preferStandardPad,
    )
    val trackpadSurface: @Composable (Modifier) -> Unit = { slotModifier ->
        ThemedSurface(
            role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
            shape = look.panelShape,
            containerColor = cs.surfaceContainerLow,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            modifier = slotModifier
                .clip(look.panelShape)
                .pipBoyTacticalPanelFrame(
                    enabled = isPipBoy,
                    color = pipBoyTrackpadAccent,
                )
                .linkpointDpadCapture(
                    shape = look.panelShape,
                    enabled = driveState.inputEnabled,
                    captureEnabled = driveState.inputEnabled && !worldKeyboardFocusActive,
                    onCapturedKeyEvent = { event ->
                        if (!driveState.inputEnabled || worldKeyboardFocusActive) return@linkpointDpadCapture false
                        if (event.type != KeyEventType.KeyDown) return@linkpointDpadCapture false
                        when (classifyKeypadZoomKey(event.key, event.type)) {
                            KeypadZoomAction.ZOOM_IN -> {
                                zoomIn()
                                return@linkpointDpadCapture true
                            }

                            KeypadZoomAction.ZOOM_OUT -> {
                                zoomOut()
                                return@linkpointDpadCapture true
                            }

                            null -> Unit
                        }
                        when (event.key) {
                            Key.DirectionLeft -> {
                                orbitLeft()
                                true
                            }

                            Key.DirectionRight -> {
                                orbitRight()
                                true
                            }

                            Key.DirectionUp -> {
                                orbitUp()
                                true
                            }

                            Key.DirectionDown -> {
                                orbitDown()
                                true
                            }

                            else -> false
                        }
                    },
                )
                .pointerInput(cameraRig, driveState.inputEnabled) {
                    if (!driveState.inputEnabled) return@pointerInput
                    awaitEachGesture {
                        val _ = awaitFirstDown(requireUnconsumed = false)
                        val gestureStartedInMouselook = cameraRig.mode == CameraMode.MOUSELOOK
                        var multiTouchSeen = currentEvent.changes.count { it.pressed } >= 2
                        var twoFingerPanAccumX = 0f
                        var twoFingerPanAccumY = 0f
                        var twoFingerPanEngaged = false
                        var pinchSpreadAccumPx = 0f
                        var pinchSeen = false
                        var mouselookExitAccumMeters = 0f
                        do {
                            val event = awaitPointerEvent()
                            val canceled = event.changes.any { it.isConsumed }
                            if (canceled) break
                            val pressedCount = event.changes.count { it.pressed }
                            val pointerTopologyStable = event.changes.none { it.pressed != it.previousPressed }
                            if (pressedCount >= 2) {
                                multiTouchSeen = true
                                if (!pointerTopologyStable) {
                                    mouselookExitAccumMeters = 0f
                                    if (!pinchSeen) {
                                        pinchSpreadAccumPx = 0f
                                    }
                                    if (!twoFingerPanEngaged) {
                                        twoFingerPanAccumX = 0f
                                        twoFingerPanAccumY = 0f
                                    }
                                } else {
                                    val zoom = event.calculateZoom()
                                    val pan = event.calculatePan()
                                    val currentCentroidSize = event.calculateCentroidSize(useCurrent = true)
                                    val previousCentroidSize = event.calculateCentroidSize(useCurrent = false)
                                    if (!twoFingerPanEngaged) {
                                        if (!pinchSeen && currentCentroidSize.isFinite() && previousCentroidSize.isFinite()) {
                                            pinchSpreadAccumPx += currentCentroidSize - previousCentroidSize
                                            if (abs(pinchSpreadAccumPx) > TRACKPAD_PINCH_DEADZONE_PX) {
                                                // A pinch wins over centroid drift until every finger lifts.
                                                pinchSeen = true
                                                twoFingerPanAccumX = 0f
                                                twoFingerPanAccumY = 0f
                                            }
                                        }
                                        if (pinchSeen && zoom.isFinite() && zoom > 0f && abs(zoom - 1f) > 0.001f) {
                                            val deltaMeters = ViewportTouchController.pinchRatioToDeltaMeters(
                                                currentDistance = cameraRig.distance,
                                                pinchRatio = zoom,
                                            )
                                            if (deltaMeters.isFinite()) {
                                                if (cameraRig.mode == CameraMode.MOUSELOOK) {
                                                    if (deltaMeters > 0f) {
                                                        mouselookExitAccumMeters += deltaMeters
                                                        if (mouselookExitAccumMeters > TRACKPAD_MOUSELOOK_EXIT_THRESHOLD_METERS) {
                                                            val exitDelta = mouselookExitAccumMeters
                                                            mouselookExitAccumMeters = 0f
                                                            cameraRig.zoom(exitDelta)
                                                        }
                                                    } else {
                                                        mouselookExitAccumMeters = 0f
                                                    }
                                                } else {
                                                    mouselookExitAccumMeters = 0f
                                                    cameraRig.zoom(deltaMeters)
                                                }
                                            }
                                        }
                                    }
                                    if (!pinchSeen && !gestureStartedInMouselook && cameraRig.mode != CameraMode.MOUSELOOK) {
                                        if (
                                            pan.x.isFinite() &&
                                            pan.y.isFinite() &&
                                            (abs(pan.x) > 0.01f || abs(pan.y) > 0.01f)
                                        ) {
                                            if (!twoFingerPanEngaged) {
                                                twoFingerPanAccumX += pan.x
                                                twoFingerPanAccumY += pan.y
                                                val distSq =
                                                    twoFingerPanAccumX * twoFingerPanAccumX +
                                                        twoFingerPanAccumY * twoFingerPanAccumY
                                                val deadzoneSq =
                                                    TRACKPAD_TWO_FINGER_PAN_DEADZONE_PX *
                                                        TRACKPAD_TWO_FINGER_PAN_DEADZONE_PX
                                                if (distSq > deadzoneSq) {
                                                    twoFingerPanEngaged = true
                                                    pinchSpreadAccumPx = 0f
                                                    cameraRig.handleTwoFingerPan(pan.x, pan.y)
                                                }
                                            } else {
                                                cameraRig.handleTwoFingerPan(pan.x, pan.y)
                                            }
                                        }
                                    } else {
                                        twoFingerPanAccumX = 0f
                                        twoFingerPanAccumY = 0f
                                        twoFingerPanEngaged = false
                                    }
                                }
                                event.changes.forEach { change ->
                                    if (change.positionChanged()) {
                                        change.consume()
                                    }
                                }
                            } else {
                                mouselookExitAccumMeters = 0f
                                if (!pinchSeen) {
                                    pinchSpreadAccumPx = 0f
                                }
                                twoFingerPanAccumX = 0f
                                twoFingerPanAccumY = 0f
                                twoFingerPanEngaged = false
                                if (pressedCount == 1 && !multiTouchSeen) {
                                    if (pointerTopologyStable) {
                                        val pan = event.calculatePan()
                                        if (
                                            pan.x.isFinite() &&
                                            pan.y.isFinite() &&
                                            (abs(pan.x) > 0.01f || abs(pan.y) > 0.01f)
                                        ) {
                                            cameraRig.handleTouchDrag(
                                                deltaXPx = pan.x,
                                                deltaYPx = pan.y,
                                            )
                                            event.changes.forEach { change ->
                                                if (change.positionChanged()) {
                                                    change.consume()
                                                }
                                            }
                                        }
                                    }
                                } else if (pressedCount == 1) {
                                    event.changes.forEach { change ->
                                        if (change.positionChanged()) {
                                            change.consume()
                                        }
                                    }
                                }
                            }
                        } while (pressedCount > 0)
                    }
                }
                .semantics {
                    contentDescription = trackpadCd
                    if (driveState.inputEnabled) {
                        customActions = listOf(
                            audioCustomAccessibilityAction(orbitLeftLabel, performUiAudio) {
                                orbitLeft()
                                true
                            },
                            audioCustomAccessibilityAction(orbitRightLabel, performUiAudio) {
                                orbitRight()
                                true
                            },
                            audioCustomAccessibilityAction(orbitUpLabel, performUiAudio) {
                                orbitUp()
                                true
                            },
                            audioCustomAccessibilityAction(orbitDownLabel, performUiAudio) {
                                orbitDown()
                                true
                            },
                            audioCustomAccessibilityAction(zoomInLabel, performUiAudio) {
                                zoomIn()
                                true
                            },
                            audioCustomAccessibilityAction(zoomOutLabel, performUiAudio) {
                                zoomOut()
                                true
                            },
                            audioCustomAccessibilityAction(resetCameraLabel, performUiAudio) {
                                resetCamera()
                                true
                            },
                        )
                    } else {
                        disabled()
                    }
                }
                .testTag("world_touch_cockpit_trackpad_surface"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(LocalLinkpointDensity.current.cardPadding),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.TouchInteract,
                        contentDescription = null,
                        tint = contentCs.primary,
                        modifier = Modifier.size(28.dp),
                    )
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.world_touch_cockpit_trackpad_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.world_touch_cockpit_trackpad_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = stringResource(
                            if (showWornHuds) {
                                FeatureWorldToolsR.string.world_touch_cockpit_hud_visible_badge
                            } else {
                                FeatureWorldToolsR.string.world_touch_cockpit_hud_free_badge
                            },
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = contentCs.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }

    val scrollState = rememberScrollState()
    val posture = LocalWindowPosture.current
    val windowWidthDp = rememberWindowWidthDp()
    val bookLeadingPaneWidthDp = rememberBookLeadingPaneWidthDp(viewportWidthDp = windowWidthDp)
    var containerOriginInWindow by remember { mutableStateOf(Offset.Zero) }
    var containerWidthPx by remember { mutableFloatStateOf(0f) }
    var containerHeightPx by remember { mutableFloatStateOf(0f) }

    BoxWithConstraints(
        modifier = modifier.onGloballyPositioned { coords ->
            val nextOrigin = coords.positionInWindow()
            val nextWidth = coords.size.width.toFloat()
            val nextHeight = coords.size.height.toFloat()
            if (nextOrigin != containerOriginInWindow) containerOriginInWindow = nextOrigin
            if (nextWidth != containerWidthPx) containerWidthPx = nextWidth
            if (nextHeight != containerHeightPx) containerHeightPx = nextHeight
        },
    ) {
        val density = LocalLinkpointDensity.current
        val useCompactHeight = compactHeight
        val panePadding = if (useCompactHeight) density.microSpacing else density.listSpacing
        val paneSpacing = if (useCompactHeight) density.microSpacing else LocalLinkpointLook.current.densityTokens.listSpacing
        val effectiveContainerWidthPx = if (containerWidthPx > 0f) containerWidthPx else constraints.maxWidth.toFloat()
        val effectiveContainerHeightPx = if (containerHeightPx > 0f) containerHeightPx else constraints.maxHeight.toFloat()
        val foldablePaneContentWidthDp = bookLeadingPaneWidthDp?.let { (it - panePadding * 2).coerceAtLeast(0.dp) }
        val useRow = shouldUseRowForCameraTrackpadPane(
            maxWidth = (maxWidth - panePadding * 2).coerceAtLeast(0.dp),
            vehicleCockpitActive = vehicleCaps.cockpitActive,
            effectiveFontScale = currentEffectiveFontScale(),
            foldablePaneWidthDp = foldablePaneContentWidthDp,
        )
        val useSideControlsStrip = useRow && useCompactHeight && maxWidth >= HUD_SHORT_VIEWPORT_MAX_HEIGHT
        val isRightPlacement = driveState.thumbstickPlacement == ThumbstickPlacement.RIGHT
        val hasTabletopHinge = posture.isTabletop && (
            posture.hingeBoundsPx?.let { bounds ->
                with(LocalDensity.current) {
                    computeHingeSplitGeometry(
                        containerOriginPx = containerOriginInWindow.y,
                        containerSizePx = effectiveContainerHeightPx,
                        hingeStartPx = bounds.top.toFloat(),
                        hingeEndPx = bounds.bottom.toFloat(),
                        minHingeGapPx = resolveMinHingeGapDp(posture).dp.toPx(),
                        minPaneSizePx = DEFAULT_MIN_PANE_SIZE_DP.dp.toPx(),
                    ) != null
                }
            } ?: false
            )
        val trackpadLayoutMode = when {
            posture.isBook -> CameraTrackpadLayoutMode.BOOK
            hasTabletopHinge -> CameraTrackpadLayoutMode.TABLETOP
            else -> CameraTrackpadLayoutMode.FLAT
        }
        val trackpadLayoutTransitionKey = CameraTrackpadLayoutTransitionKey(
            mode = trackpadLayoutMode,
            isRightPlacement = isRightPlacement,
            useRow = useRow,
            useSideControlsStrip = useSideControlsStrip,
            useCompactHeight = useCompactHeight,
        )
        val controlsSlot = rememberMovableSlot<Boolean>(
            transitionKey = trackpadLayoutTransitionKey,
        ) { asRow, focusModifier ->
            CameraTrackpadControlsContent(
                asRow = asRow,
                cameraRig = cameraRig,
                bodyYawRadiansProvider = bodyYawRadiansProvider,
                driveState = driveState,
                driveCallbacks = driveCallbacks,
                driveInteractions = driveInteractions,
                borderWidth = look.controlBorderWidth,
                compactSpacing = density.compactSpacing,
                paneSpacing = paneSpacing,
                performHaptic = performHaptic,
                modifier = focusModifier,
            )
        }
        val movableTrackpadSurface = rememberMovableSlot(
            transitionKey = trackpadLayoutTransitionKey,
        ) { slotModifier ->
            trackpadSurface(slotModifier)
        }
        val drivePadContent = rememberMovableSlot<Pair<Modifier, Boolean>>(
            transitionKey = trackpadLayoutTransitionKey,
        ) { (slotModifier, enableScroll), focusModifier ->
            TouchCockpitDrivePadColumn(
                driveState = driveState,
                driveCallbacks = driveCallbacks,
                driveInteractions = driveInteractions,
                modifier = slotModifier.then(focusModifier),
                compactHeight = useCompactHeight,
                enableVerticalScroll = enableScroll,
            )
        }
        val bottomControlsContent: @Composable () -> Unit = {
            if (useCompactHeight) {
                LinkpointHorizontalScrollStrip(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("world_touch_cockpit_compact_bottom_controls"),
                    horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    controlsSlot(true)
                }
            } else {
                // Integrated locomotion & posture action strip (Jump/Crouch or Up/Down while flying, Fly, Always Run, Ground Sit)
                controlsSlot(false)
            }
        }

        when {
            posture.isBook -> CameraTrackpadBookPane(
                posture = posture,
                containerOriginInWindow = containerOriginInWindow,
                containerWidthPx = effectiveContainerWidthPx,
                containerHeightPx = effectiveContainerHeightPx,
                isRightPlacement = isRightPlacement,
                panePadding = panePadding,
                paneSpacing = paneSpacing,
                drivePadContent = drivePadContent,
                movableTrackpadSurface = movableTrackpadSurface,
                bottomControlsContent = bottomControlsContent,
            )

            hasTabletopHinge -> CameraTrackpadTabletopPane(
                posture = posture,
                containerOriginInWindow = containerOriginInWindow,
                containerWidthPx = effectiveContainerWidthPx,
                containerHeightPx = effectiveContainerHeightPx,
                panePadding = panePadding,
                paneSpacing = paneSpacing,
                compactSpacing = density.compactSpacing,
                drivePadContent = drivePadContent,
                movableTrackpadSurface = movableTrackpadSurface,
                controlsSlot = controlsSlot,
            )

            else -> CameraTrackpadFlatLayout(
                useRow = useRow,
                useCompactHeight = useCompactHeight,
                useSideControlsStrip = useSideControlsStrip,
                isRightPlacement = isRightPlacement,
                panePadding = panePadding,
                paneSpacing = paneSpacing,
                compactSpacing = density.compactSpacing,
                scrollState = scrollState,
                drivePadContent = drivePadContent,
                movableTrackpadSurface = movableTrackpadSurface,
                controlsSlot = controlsSlot,
                bottomControlsContent = bottomControlsContent,
            )
        }
    }
}

@Composable
private fun CameraTrackpadFlatLayout(
    useRow: Boolean,
    useCompactHeight: Boolean,
    useSideControlsStrip: Boolean,
    isRightPlacement: Boolean,
    panePadding: Dp,
    paneSpacing: Dp,
    compactSpacing: Dp,
    scrollState: androidx.compose.foundation.ScrollState,
    drivePadContent: @Composable (Pair<Modifier, Boolean>) -> Unit,
    movableTrackpadSurface: @Composable (Modifier) -> Unit,
    controlsSlot: @Composable (Boolean) -> Unit,
    bottomControlsContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val flatDrivePadContent: @Composable (Modifier) -> Unit = { slotModifier ->
        drivePadContent(slotModifier to (useCompactHeight && useRow))
    }
    val flatTrackpadContent: @Composable (Modifier) -> Unit = { slotModifier ->
        movableTrackpadSurface(slotModifier)
    }
    val reflowContent: @Composable (Modifier) -> Unit = { reflowModifier ->
        if (isRightPlacement) {
            MovableReflowRowOrColumn(
                useRow = useRow,
                modifier = reflowModifier,
                horizontalSpacing = paneSpacing,
                verticalSpacing = paneSpacing,
                rowVerticalAlignment = Alignment.CenterVertically,
                columnHorizontalAlignment = Alignment.CenterHorizontally,
                primaryRowModifier = { Modifier.weight(1f).fillMaxHeight() },
                secondaryRowModifier = { Modifier },
                primaryColumnModifier = { Modifier.fillMaxWidth().heightIn(min = 160.dp) },
                secondaryColumnModifier = { Modifier },
                primaryContent = flatTrackpadContent,
                secondaryContent = flatDrivePadContent,
            )
        } else {
            MovableReflowRowOrColumn(
                useRow = useRow,
                modifier = reflowModifier,
                horizontalSpacing = paneSpacing,
                verticalSpacing = paneSpacing,
                rowVerticalAlignment = Alignment.CenterVertically,
                columnHorizontalAlignment = Alignment.CenterHorizontally,
                primaryRowModifier = { Modifier },
                secondaryRowModifier = { Modifier.weight(1f).fillMaxHeight() },
                primaryColumnModifier = { Modifier },
                secondaryColumnModifier = { Modifier.fillMaxWidth().heightIn(min = 160.dp) },
                primaryContent = flatDrivePadContent,
                secondaryContent = flatTrackpadContent,
            )
        }
    }
    val columnModifier = if (useRow) {
        modifier
            .fillMaxSize()
            .padding(panePadding)
    } else {
        modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(panePadding)
    }
    Column(
        modifier = columnModifier,
        verticalArrangement = Arrangement.spacedBy(paneSpacing),
    ) {
        if (useSideControlsStrip) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(paneSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                reflowContent(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
                Column(
                    modifier = Modifier
                        .weight(0.38f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                        .testTag("world_touch_cockpit_compact_side_controls"),
                    verticalArrangement = Arrangement.spacedBy(compactSpacing),
                ) {
                    controlsSlot(false)
                }
            }
        } else {
            val reflowModifier = if (useRow) {
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
            } else {
                Modifier.fillMaxWidth()
            }
            reflowContent(reflowModifier)
            bottomControlsContent()
        }
    }
}

@Composable
private fun CameraTrackpadBookPane(
    posture: WindowPostureState,
    containerOriginInWindow: Offset,
    containerWidthPx: Float,
    containerHeightPx: Float,
    isRightPlacement: Boolean,
    panePadding: Dp,
    paneSpacing: Dp,
    drivePadContent: @Composable (Pair<Modifier, Boolean>) -> Unit,
    movableTrackpadSurface: @Composable (Modifier) -> Unit,
    bottomControlsContent: @Composable () -> Unit,
) {
    val drivePane: @Composable (Modifier) -> Unit = { paneModifier ->
        Box(
            modifier = paneModifier.padding(panePadding),
            contentAlignment = Alignment.Center,
        ) {
            drivePadContent(Modifier to true)
        }
    }
    val trackpadPane: @Composable (Modifier) -> Unit = { paneModifier ->
        Column(
            modifier = paneModifier.padding(panePadding),
            verticalArrangement = Arrangement.spacedBy(paneSpacing),
        ) {
            movableTrackpadSurface(
                Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            )
            bottomControlsContent()
        }
    }
    FoldableTwoPaneScaffold(
        splitMode = SplitCockpitMode.BOOK,
        posture = posture,
        containerOriginInWindow = containerOriginInWindow,
        containerWidthPx = containerWidthPx,
        containerHeightPx = containerHeightPx,
        fallbackToSinglePaneInBookWithoutHinge = true,
        primaryContent = { paneModifier ->
            if (isRightPlacement) {
                trackpadPane(paneModifier)
            } else {
                drivePane(paneModifier)
            }
        },
        secondaryContent = { paneModifier ->
            if (isRightPlacement) {
                drivePane(paneModifier)
            } else {
                trackpadPane(paneModifier)
            }
        },
    )
}

@Composable
private fun CameraTrackpadTabletopPane(
    posture: WindowPostureState,
    containerOriginInWindow: Offset,
    containerWidthPx: Float,
    containerHeightPx: Float,
    panePadding: Dp,
    paneSpacing: Dp,
    compactSpacing: Dp,
    drivePadContent: @Composable (Pair<Modifier, Boolean>) -> Unit,
    movableTrackpadSurface: @Composable (Modifier) -> Unit,
    controlsSlot: @Composable (Boolean) -> Unit,
) {
    FoldableTwoPaneScaffold(
        splitMode = SplitCockpitMode.TABLETOP,
        posture = posture,
        containerOriginInWindow = containerOriginInWindow,
        containerWidthPx = containerWidthPx,
        containerHeightPx = containerHeightPx,
        fallbackToSinglePaneInTabletopWithoutHinge = true,
        primaryContent = { paneModifier ->
            Box(modifier = paneModifier.padding(panePadding)) {
                movableTrackpadSurface(Modifier.fillMaxSize())
            }
        },
        secondaryContent = { paneModifier ->
            Column(
                modifier = paneModifier.padding(panePadding),
                verticalArrangement = Arrangement.spacedBy(paneSpacing),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    drivePadContent(Modifier to true)
                }
                LinkpointHorizontalScrollStrip(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("world_touch_cockpit_compact_bottom_controls"),
                    horizontalArrangement = Arrangement.spacedBy(compactSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    controlsSlot(true)
                }
            }
        },
    )
}

@Composable
private fun CameraTrackpadControlsContent(
    asRow: Boolean,
    cameraRig: CameraRig,
    bodyYawRadiansProvider: () -> Float,
    driveState: TouchCockpitDriveState,
    driveCallbacks: TouchCockpitDriveCallbacks,
    driveInteractions: TouchCockpitDriveInteractions,
    borderWidth: Dp,
    compactSpacing: Dp,
    paneSpacing: Dp,
    performHaptic: (HapticEffect) -> Unit,
    modifier: Modifier = Modifier,
) {
    val orbitLeftLabel = stringResource(FeatureWorldToolsR.string.world_touch_cockpit_orbit_left)
    val orbitRightLabel = stringResource(FeatureWorldToolsR.string.world_touch_cockpit_orbit_right)
    val orbitUpLabel = stringResource(FeatureWorldToolsR.string.world_touch_cockpit_orbit_up)
    val orbitDownLabel = stringResource(FeatureWorldToolsR.string.world_touch_cockpit_orbit_down)
    val zoomInLabel = stringResource(FeatureWorldToolsR.string.world_touch_cockpit_zoom_in)
    val zoomOutLabel = stringResource(FeatureWorldToolsR.string.world_touch_cockpit_zoom_out)
    val resetCameraLabel = stringResource(FeatureWorldToolsR.string.world_touch_cockpit_preset_reset)
    val presets: @Composable () -> Unit = {
        CameraTrackpadPresetButtons(
            inputEnabled = driveState.inputEnabled,
            performHaptic = performHaptic,
            orbitLeft = { cameraRig.handleTouchDrag(deltaXPx = -TRACKPAD_KEY_ORBIT_STEP_PX, deltaYPx = 0f) },
            orbitRight = { cameraRig.handleTouchDrag(deltaXPx = TRACKPAD_KEY_ORBIT_STEP_PX, deltaYPx = 0f) },
            orbitUp = { cameraRig.handleTouchDrag(deltaXPx = 0f, deltaYPx = -TRACKPAD_KEY_ORBIT_STEP_PX) },
            orbitDown = { cameraRig.handleTouchDrag(deltaXPx = 0f, deltaYPx = TRACKPAD_KEY_ORBIT_STEP_PX) },
            zoomIn = { cameraRig.zoom(-TRACKPAD_ZOOM_STEP_METERS) },
            zoomOut = { cameraRig.zoom(TRACKPAD_ZOOM_STEP_METERS) },
            resetCamera = { cameraRig.resetToDefault(bodyYawRadiansProvider()) },
            onSnapPreset = { preset -> cameraRig.snapToPreset(preset, bodyYawRadiansProvider()) },
            orbitLeftLabel = orbitLeftLabel,
            orbitRightLabel = orbitRightLabel,
            orbitUpLabel = orbitUpLabel,
            orbitDownLabel = orbitDownLabel,
            zoomInLabel = zoomInLabel,
            zoomOutLabel = zoomOutLabel,
            resetCameraLabel = resetCameraLabel,
        )
    }
    if (asRow) {
        Row(
            modifier = modifier,
            horizontalArrangement = Arrangement.spacedBy(compactSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TouchCockpitPostureRow(
                driveState = driveState,
                driveCallbacks = driveCallbacks,
                driveInteractions = driveInteractions,
                borderWidth = borderWidth,
                asRow = true,
            )
            presets()
        }
    } else {
        Column(
            modifier = modifier,
            verticalArrangement = Arrangement.spacedBy(paneSpacing),
        ) {
            TouchCockpitPostureRow(
                driveState = driveState,
                driveCallbacks = driveCallbacks,
                driveInteractions = driveInteractions,
                borderWidth = borderWidth,
                asRow = false,
            )
            ThemedFlowActionRow { presets() }
        }
    }
}

@Composable
private fun CameraTrackpadPresetButtons(
    inputEnabled: Boolean,
    performHaptic: (HapticEffect) -> Unit,
    orbitLeft: () -> Unit,
    orbitRight: () -> Unit,
    orbitUp: () -> Unit,
    orbitDown: () -> Unit,
    zoomIn: () -> Unit,
    zoomOut: () -> Unit,
    resetCamera: () -> Unit,
    onSnapPreset: (CameraSnapPreset) -> Unit,
    orbitLeftLabel: String,
    orbitRightLabel: String,
    orbitUpLabel: String,
    orbitDownLabel: String,
    zoomInLabel: String,
    zoomOutLabel: String,
    resetCameraLabel: String,
) {
    val look = LocalLinkpointLook.current
    val labelMaxLines = currentScaledControlLabelMaxLines()
    ThemedButton(
        onClick = {
            performHaptic(HapticEffect.CHIP_TAP)
            orbitLeft()
        },
        enabled = inputEnabled,
        variant = ThemedButtonVariant.TONAL,
        shape = look.chipShape,
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .testTag("world_touch_cockpit_orbit_left"),
    ) {
        Icon(LinkpointIcons.Nav.ChevronLeft, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.size(LocalLinkpointDensity.current.microSpacing))
        Text(orbitLeftLabel, maxLines = labelMaxLines, softWrap = true, overflow = TextOverflow.Ellipsis)
    }
    ThemedButton(
        onClick = {
            performHaptic(HapticEffect.CHIP_TAP)
            orbitRight()
        },
        enabled = inputEnabled,
        variant = ThemedButtonVariant.TONAL,
        shape = look.chipShape,
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .testTag("world_touch_cockpit_orbit_right"),
    ) {
        Icon(LinkpointIcons.Nav.ChevronRight, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.size(LocalLinkpointDensity.current.microSpacing))
        Text(orbitRightLabel, maxLines = labelMaxLines, softWrap = true, overflow = TextOverflow.Ellipsis)
    }
    ThemedButton(
        onClick = {
            performHaptic(HapticEffect.CHIP_TAP)
            orbitUp()
        },
        enabled = inputEnabled,
        variant = ThemedButtonVariant.TONAL,
        shape = look.chipShape,
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .testTag("world_touch_cockpit_orbit_up"),
    ) {
        Icon(LinkpointIcons.Nav.ChevronUp, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.size(LocalLinkpointDensity.current.microSpacing))
        Text(orbitUpLabel, maxLines = labelMaxLines, softWrap = true, overflow = TextOverflow.Ellipsis)
    }
    ThemedButton(
        onClick = {
            performHaptic(HapticEffect.CHIP_TAP)
            orbitDown()
        },
        enabled = inputEnabled,
        variant = ThemedButtonVariant.TONAL,
        shape = look.chipShape,
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .testTag("world_touch_cockpit_orbit_down"),
    ) {
        Icon(LinkpointIcons.Nav.ChevronDown, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.size(LocalLinkpointDensity.current.microSpacing))
        Text(orbitDownLabel, maxLines = labelMaxLines, softWrap = true, overflow = TextOverflow.Ellipsis)
    }
    ThemedButton(
        onClick = {
            performHaptic(HapticEffect.CHIP_TAP)
            zoomIn()
        },
        enabled = inputEnabled,
        variant = ThemedButtonVariant.TONAL,
        shape = look.chipShape,
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .testTag("world_touch_cockpit_zoom_in"),
    ) {
        Icon(LinkpointIcons.Action.Add, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.size(LocalLinkpointDensity.current.microSpacing))
        Text(zoomInLabel, maxLines = labelMaxLines, softWrap = true, overflow = TextOverflow.Ellipsis)
    }
    ThemedButton(
        onClick = {
            performHaptic(HapticEffect.CHIP_TAP)
            zoomOut()
        },
        enabled = inputEnabled,
        variant = ThemedButtonVariant.TONAL,
        shape = look.chipShape,
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .testTag("world_touch_cockpit_zoom_out"),
    ) {
        Icon(LinkpointIcons.Action.Decrease, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.size(LocalLinkpointDensity.current.microSpacing))
        Text(zoomOutLabel, maxLines = labelMaxLines, softWrap = true, overflow = TextOverflow.Ellipsis)
    }
    ThemedButton(
        onClick = {
            performHaptic(HapticEffect.CHIP_TAP)
            onSnapPreset(CameraSnapPreset.BEHIND)
        },
        enabled = inputEnabled,
        variant = ThemedButtonVariant.OUTLINED,
        shape = look.chipShape,
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .testTag("world_touch_cockpit_preset_behind"),
    ) {
        Text(stringResource(FeatureWorldToolsR.string.world_touch_cockpit_preset_behind), maxLines = labelMaxLines, softWrap = true, overflow = TextOverflow.Ellipsis)
    }
    ThemedButton(
        onClick = {
            performHaptic(HapticEffect.CHIP_TAP)
            onSnapPreset(CameraSnapPreset.FRONT)
        },
        enabled = inputEnabled,
        variant = ThemedButtonVariant.OUTLINED,
        shape = look.chipShape,
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .testTag("world_touch_cockpit_preset_front"),
    ) {
        Text(stringResource(FeatureWorldToolsR.string.world_touch_cockpit_preset_front), maxLines = labelMaxLines, softWrap = true, overflow = TextOverflow.Ellipsis)
    }
    ThemedButton(
        onClick = {
            performHaptic(HapticEffect.CHIP_TAP)
            onSnapPreset(CameraSnapPreset.OVERHEAD)
        },
        enabled = inputEnabled,
        variant = ThemedButtonVariant.OUTLINED,
        shape = look.chipShape,
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .testTag("world_touch_cockpit_preset_overhead"),
    ) {
        Text(stringResource(FeatureWorldToolsR.string.world_touch_cockpit_preset_overhead), maxLines = labelMaxLines, softWrap = true, overflow = TextOverflow.Ellipsis)
    }
    ThemedButton(
        onClick = {
            performHaptic(HapticEffect.CHIP_TAP)
            resetCamera()
        },
        enabled = inputEnabled,
        variant = ThemedButtonVariant.OUTLINED,
        shape = look.chipShape,
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .testTag("world_touch_cockpit_preset_reset"),
    ) {
        Text(resetCameraLabel, maxLines = labelMaxLines, softWrap = true, overflow = TextOverflow.Ellipsis)
    }
}
