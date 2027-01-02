package app.linkpoint.viewer.ui

import android.content.Context
import android.view.MotionEvent
import android.view.SurfaceView
import android.view.View
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.diagnostics.BugReportSeverity
import app.linkpoint.core.worlds.MoveInput
import app.linkpoint.core.worlds.WorldSession
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.input.InputAxesState
import app.linkpoint.viewer.input.InputConfig
import app.linkpoint.viewer.input.WorldAction
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.HingeSafeModalFrame
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHoldActionButton
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.linkpointFocusable
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.rememberPredictiveBackPreviewState
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import app.linkpoint.viewer.ui.components.resolveThemedCardHorizontalPadding
import app.linkpoint.viewer.world.NativeGraphicsLoader
import app.linkpoint.viewer.world.PlanetRenderSettings
import app.linkpoint.viewer.world.PlanetRenderSurface
import app.linkpoint.viewer.world.RenderBackendProbe
import app.linkpoint.viewer.world.VulkanCapabilityInfo
import app.linkpoint.viewer.world.evaluatePlanetPreFlight
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

private const val HOLD_PAD_TAP_PULSE_MS = 180L
private const val READOUT_POLL_MS = 250L

internal const val PLANET_TOUCH_TURN_RATE_RAD_PER_SEC = 1.8
internal const val PLANET_TOUCH_PITCH_RATE_RAD_PER_SEC = 1.2
internal const val PLANET_LOOK_YAW_RATE_RAD_PER_SEC = 2.2
internal const val PLANET_LOOK_PITCH_RATE_RAD_PER_SEC = 1.8

private data class PlanetReadoutSnapshot(
    val x: Double,
    val y: Double,
    val z: Double,
    val grounded: Boolean,
)

/**
 * Thread-safe merger for [PlanetScreen] touch [PlanetHoldAction] state, one-shot jump latch,
 * and hardware [InputAxesState] from `host.worldInput`.
 */
internal class PlanetInputController(
    val inputRef: AtomicReference<MoveInput> = AtomicReference(MoveInput.NONE),
) {
    private val lock = Any()
    private var turnLeftHeld = false
    private var turnRightHeld = false
    private var lookUpHeld = false
    private var lookDownHeld = false
    private var strafeLeftHeld = false
    private var strafeRightHeld = false
    private var forwardHeld = false
    private var backwardHeld = false
    private var ascendHeld = false
    private var descendHeld = false
    private var pendingJump = false
    private var flyEnabled = false
    private var hardwareAxes = InputAxesState()
    private var inputConfig = InputConfig.DEFAULT

    fun setTurnLeft(held: Boolean) = updateLocked { turnLeftHeld = held }
    fun setTurnRight(held: Boolean) = updateLocked { turnRightHeld = held }
    fun setLookUp(held: Boolean) = updateLocked { lookUpHeld = held }
    fun setLookDown(held: Boolean) = updateLocked { lookDownHeld = held }
    fun setStrafeLeft(held: Boolean) = updateLocked { strafeLeftHeld = held }
    fun setStrafeRight(held: Boolean) = updateLocked { strafeRightHeld = held }
    fun setForward(held: Boolean) = updateLocked { forwardHeld = held }
    fun setBackward(held: Boolean) = updateLocked { backwardHeld = held }
    fun setAscend(held: Boolean) = updateLocked { ascendHeld = held }
    fun setDescend(held: Boolean) = updateLocked { descendHeld = held }

    fun setFly(enabled: Boolean) = updateLocked {
        flyEnabled = enabled
        if (!enabled) {
            ascendHeld = false
            descendHeld = false
        }
    }

    /** Latch a single-tick jump impulse consumed by [consumeForTick] without spawning threads. */
    fun triggerJump() = updateLocked {
        pendingJump = true
    }

    fun updateHardwareInput(axes: InputAxesState, config: InputConfig) = updateLocked {
        hardwareAxes = axes
        inputConfig = config
    }

    /** Clears all held movement axes on focus loss or window blur while preserving fly mode. */
    fun releaseHeldAxes() = updateLocked {
        turnLeftHeld = false
        turnRightHeld = false
        lookUpHeld = false
        lookDownHeld = false
        strafeLeftHeld = false
        strafeRightHeld = false
        forwardHeld = false
        backwardHeld = false
        ascendHeld = false
        descendHeld = false
        pendingJump = false
        hardwareAxes = InputAxesState()
    }

    /** Clears all held touch/hardware movement and pending jump on lifecycle pause or dispose. */
    fun resetForPause() {
        synchronized(lock) {
            turnLeftHeld = false
            turnRightHeld = false
            lookUpHeld = false
            lookDownHeld = false
            strafeLeftHeld = false
            strafeRightHeld = false
            forwardHeld = false
            backwardHeld = false
            ascendHeld = false
            descendHeld = false
            pendingJump = false
            hardwareAxes = InputAxesState()
            inputRef.set(MoveInput.NONE)
        }
    }

    /** Restores merged state (such as active fly toggle) when the screen resumes. */
    fun syncOnResume(axes: InputAxesState, config: InputConfig) = updateLocked {
        hardwareAxes = axes
        inputConfig = config
    }

    /**
     * Reads the merged [MoveInput] for the current renderer frame and atomically consumes
     * any latched one-shot jump impulse so it fires for a single simulation tick.
     */
    fun consumeForTick(): MoveInput = synchronized(lock) {
        val merged = buildMergedInputLocked(includeJumpLatch = true)
        if (pendingJump) {
            pendingJump = false
            inputRef.set(buildMergedInputLocked(includeJumpLatch = false))
        } else {
            inputRef.set(merged)
        }
        merged
    }

    private fun updateLocked(block: () -> Unit) {
        synchronized(lock) {
            block()
            inputRef.set(buildMergedInputLocked(includeJumpLatch = true))
        }
    }

    private fun buildMergedInputLocked(includeJumpLatch: Boolean): MoveInput {
        val touchForward = (if (forwardHeld) 1.0 else 0.0) - (if (backwardHeld) 1.0 else 0.0)
        val touchStrafe = (if (strafeRightHeld) 1.0 else 0.0) - (if (strafeLeftHeld) 1.0 else 0.0)
        val touchYawRate =
            ((if (turnLeftHeld) 1.0 else 0.0) - (if (turnRightHeld) 1.0 else 0.0)) * PLANET_TOUCH_TURN_RATE_RAD_PER_SEC
        val touchPitchRate =
            ((if (lookUpHeld) 1.0 else 0.0) - (if (lookDownHeld) 1.0 else 0.0)) * PLANET_TOUCH_PITCH_RATE_RAD_PER_SEC

        // WorldInput.moveStrafe uses +1 = left, -1 = right; MoveInput.strafe uses +1 = right.
        val forward = (touchForward + hardwareAxes.moveForward.toDouble()).coerceIn(-1.0, 1.0)
        val strafe = (touchStrafe - hardwareAxes.moveStrafe.toDouble()).coerceIn(-1.0, 1.0)
        val yawRate = touchYawRate +
            hardwareAxes.turnYaw.toDouble() * inputConfig.turnSpeedRadPerSec.toDouble() -
            hardwareAxes.lookYaw.toDouble() * PLANET_LOOK_YAW_RATE_RAD_PER_SEC
        val pitchRate = touchPitchRate +
            hardwareAxes.lookPitch.toDouble() * PLANET_LOOK_PITCH_RATE_RAD_PER_SEC
        val jump = (includeJumpLatch && pendingJump) || ascendHeld || hardwareAxes.moveUp > 0.5f || hardwareAxes.primaryFire
        val descend = descendHeld || hardwareAxes.moveUp < -0.5f

        return MoveInput(
            strafe = strafe,
            forward = forward,
            yawRate = yawRate,
            pitchRate = pitchRate,
            jump = jump,
            descend = descend,
            fly = flyEnabled,
        )
    }
}

/**
 * B0 manifold planet screen. Controls are accessible press-and-hold / tap actions
 * arranged in a responsive two-tier dock that fits inside 360dp viewports at default
 * and 200% font scale. Movement intent is merged from touch controls and `host.worldInput`
 * into an [AtomicReference] the renderer reads each frame; the session itself is f64
 * world space (see [WorldSession]).
 */
@Composable
fun PlanetScreen(
    host: ViewerHost,
    session: WorldSession,
    isInPip: Boolean = false,
) {
    val performHaptic = rememberHapticPerformer()
    val look = LocalLinkpointLook.current
    val focusManager = LocalFocusManager.current
    val inputModeManager = LocalInputModeManager.current
    val inputController = remember(session) { PlanetInputController() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val windowInfo = LocalWindowInfo.current
    var fly by rememberSaveable { mutableStateOf(false) }
    var hudControlFocused by remember { mutableStateOf(false) }
    var surfaceViewRef by remember { mutableStateOf<SurfaceView?>(null) }
    var hudTouchRestoreNonce by remember { mutableIntStateOf(0) }
    var readoutSnapshot by remember(session) {
        val initial = session.state
        mutableStateOf(
            PlanetReadoutSnapshot(
                x = initial.position.x,
                y = initial.position.y,
                z = initial.position.z,
                grounded = initial.grounded,
            ),
        )
    }
    var showLeaveConfirm by remember(session) { mutableStateOf(false) }
    var retryNonce by remember(session) { mutableIntStateOf(0) }
    var rendererErrorDetail by remember(session) { mutableStateOf<String?>(null) }
    var activeRenderer by remember { mutableStateOf<PlanetRenderSurface?>(null) }

    val drawDistanceMeters by host.drawDistanceMeters.collectAsStateWithLifecycle()
    val maxDrawnObjects by host.maxDrawnObjects.collectAsStateWithLifecycle()
    val lodFactor by host.lodFactor.collectAsStateWithLifecycle()
    val dynamicResolutionEnabled by host.dynamicResolutionEnabled.collectAsStateWithLifecycle()
    val antiAliasingMode by host.antiAliasingMode.collectAsStateWithLifecycle()
    val batterySaverEnabled by host.batterySaverEnabled.collectAsStateWithLifecycle()
    val vsyncMode by host.vsyncMode.collectAsStateWithLifecycle()
    val frameRateCap by host.frameRateCap.collectAsStateWithLifecycle()
    val renderEngineBackend by host.renderEngineBackend.collectAsStateWithLifecycle()
    val filamentGraphicsApi by host.filamentGraphicsApi.collectAsStateWithLifecycle()
    var probedCapability by remember(session, renderEngineBackend, filamentGraphicsApi, retryNonce) {
        mutableStateOf(
            if (host.renderBackendProbeJob?.isCompleted != false) {
                val status = host.renderBackendStatus.value
                Triple(status.detectedGlesMajor, status.detectedGlesMinor, status.vulkanCapability)
            } else {
                null
            },
        )
    }

    LaunchedEffect(session, renderEngineBackend, filamentGraphicsApi, retryNonce) {
        if (probedCapability == null) {
            probedCapability = awaitSharedRenderBackendProbe(
                probeJob = host.renderBackendProbeJob,
                statusProvider = { host.renderBackendStatus.value },
            )
        }
    }

    val renderSettings = remember(
        drawDistanceMeters,
        maxDrawnObjects,
        lodFactor,
        dynamicResolutionEnabled,
        antiAliasingMode,
        batterySaverEnabled,
        vsyncMode,
        frameRateCap,
        renderEngineBackend,
        filamentGraphicsApi,
    ) {
        PlanetRenderSettings(
            drawDistanceMeters = drawDistanceMeters,
            maxDrawnObjects = maxDrawnObjects,
            lodFactor = lodFactor,
            dynamicResolutionEnabled = dynamicResolutionEnabled,
            antiAliasingMode = antiAliasingMode,
            batterySaverEnabled = batterySaverEnabled,
            vsyncMode = vsyncMode,
            frameRateCap = frameRateCap,
            renderEngineBackend = renderEngineBackend,
            filamentGraphicsApi = filamentGraphicsApi,
        )
    }

    LaunchedEffect(activeRenderer, renderSettings, isInPip) {
        activeRenderer?.updateSettings(renderSettings)
        activeRenderer?.updatePictureInPictureMode(isInPip)
    }

    LaunchedEffect(renderEngineBackend, filamentGraphicsApi) {
        rendererErrorDetail = null
    }

    LaunchedEffect(session, fly) {
        inputController.setFly(fly)
    }

    val latestIsInPip by rememberUpdatedState(isInPip)
    val latestShowLeaveConfirm by rememberUpdatedState(showLeaveConfirm)
    val primaryHudFocusRequester = remember { FocusRequester() }

    fun requestViewportFocus(clearComposeFocus: Boolean = false) {
        if (clearComposeFocus) {
            focusManager.clearFocus()
        }
        hudControlFocused = false
        val sv = surfaceViewRef ?: return
        if (sv.isAttachedToWindow && sv.isVisible) {
            sv.requestFocus()
        }
        sv.post {
            if (sv.isAttachedToWindow && sv.isVisible && !hudControlFocused && !latestShowLeaveConfirm) {
                sv.requestFocus()
            }
        }
    }

    fun releaseViewportFocusToHud() {
        host.worldInput.clearHeld()
        inputController.releaseHeldAxes()
        hudControlFocused = true
        host.worldInput.viewportFocused = false
        val focusedPrimary = runCatching {
            primaryHudFocusRequester.requestFocus()
            true
        }.onFailure { if (it is CancellationException) throw it }.getOrDefault(false)
        if (!focusedPrimary) {
            val _ = runCatching { focusManager.moveFocus(FocusDirection.Next) }
                .onFailure { if (it is CancellationException) throw it }
        }
    }

    fun requestLeaveConfirm() {
        host.worldInput.clearHeld()
        inputController.resetForPause()
        showLeaveConfirm = true
    }

    val planetBackPreviewState = rememberPredictiveBackPreviewState()
    val planetReducedMotion = rememberReducedMotionEnabled()
    // ui-audio-quiet: releases 3D viewport focus or opens ConfirmDestructiveDialog (which emits its own open cue)
    PredictiveBackHandler(enabled = !showLeaveConfirm) { progressFlow ->
        try {
            progressFlow.collect { event ->
                planetBackPreviewState.onEvent(
                    event = event,
                    reducedMotion = planetReducedMotion,
                )
            }
            planetBackPreviewState.onCompleted()
            invokePlanetBackAction(
                isTouchMode = inputModeManager.inputMode == InputMode.Touch,
                hudControlFocused = hudControlFocused,
                showLeaveConfirm = showLeaveConfirm,
                textInputFocused = host.worldInput.textInputFocused,
                onReleaseViewportFocusToHud = { releaseViewportFocusToHud() },
                onRequestLeaveConfirm = { requestLeaveConfirm() },
            )
        } catch (e: CancellationException) {
            planetBackPreviewState.onCancelled(reducedMotion = planetReducedMotion)
            throw e
        }
    }

    LaunchedEffect(hudControlFocused) {
        host.worldInput.viewportFocused = !hudControlFocused
    }

    LaunchedEffect(showLeaveConfirm, surfaceViewRef, hudTouchRestoreNonce) {
        if (shouldRestoreViewportFocusAfterOverlayClose(
                isActive = true,
                isTouchMode = inputModeManager.inputMode == InputMode.Touch,
                anyOverlayOpen = showLeaveConfirm,
                textInputFocused = host.worldInput.textInputFocused,
            )
        ) {
            requestViewportFocus(clearComposeFocus = true)
        }
    }

    LaunchedEffect(showLeaveConfirm) {
        host.worldInput.overlayOpen = showLeaveConfirm
        if (showLeaveConfirm) {
            host.worldInput.clearHeld()
            inputController.resetForPause()
        } else {
            inputController.syncOnResume(host.worldInput.axes.value, host.worldInput.config.value)
        }
    }

    DisposableEffect(lifecycleOwner, host.worldInput, inputController) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    host.worldInput.overlayOpen = latestShowLeaveConfirm
                    host.worldInput.viewportFocused = !hudControlFocused
                    host.worldInput.worldActive = true
                    if (!latestShowLeaveConfirm) {
                        inputController.syncOnResume(host.worldInput.axes.value, host.worldInput.config.value)
                    }
                }

                Lifecycle.Event.ON_PAUSE -> {
                    host.worldInput.worldActive = false
                    host.worldInput.clearHeld()
                    inputController.resetForPause()
                }

                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            host.worldInput.overlayOpen = latestShowLeaveConfirm
            host.worldInput.viewportFocused = !hudControlFocused
            host.worldInput.worldActive = true
            if (!latestShowLeaveConfirm) {
                inputController.syncOnResume(host.worldInput.axes.value, host.worldInput.config.value)
            }
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            host.worldInput.overlayOpen = false
            host.worldInput.worldActive = false
            host.worldInput.viewportFocused = true
            host.worldInput.clearHeld()
            inputController.resetForPause()
        }
    }

    LaunchedEffect(host.worldInput, inputController) {
        combine(host.worldInput.axes, host.worldInput.config) { axes, config -> axes to config }
            .collect { (axes, config) ->
                inputController.updateHardwareInput(axes, config)
            }
    }

    LaunchedEffect(host.worldInput) {
        host.worldInput.viewportFocusEscapeRequests.collect {
            if (!latestIsInPip && !latestShowLeaveConfirm && !hudControlFocused && !host.worldInput.textInputFocused) {
                releaseViewportFocusToHud()
            }
        }
    }

    LaunchedEffect(host.worldInput, inputController) {
        host.worldInput.actions.collect { action ->
            if (action == WorldAction.TOGGLE_FLY) {
                val nextFly = !fly
                fly = nextFly
                inputController.setFly(nextFly)
            }
        }
    }

    LaunchedEffect(host.worldInput, inputController) {
        host.worldInput.movementPulses.collect { action ->
            if ((action == WorldAction.JUMP_FLY_UP || action == WorldAction.PRIMARY_FIRE) && !fly) {
                inputController.triggerJump()
            }
        }
    }

    fun releaseAllMovementAxes() {
        host.worldInput.clearHeld()
        inputController.releaseHeldAxes()
    }

    DisposableEffect(session) {
        onDispose {
            inputController.resetForPause()
        }
    }

    LaunchedEffect(windowInfo.isWindowFocused) {
        if (!windowInfo.isWindowFocused) {
            releaseAllMovementAxes()
        }
    }

    LaunchedEffect(session) {
        while (true) {
            val st = session.state
            readoutSnapshot = PlanetReadoutSnapshot(
                x = st.position.x,
                y = st.position.y,
                z = st.position.z,
                grounded = st.grounded,
            )
            delay(READOUT_POLL_MS)
        }
    }

    val viewportDescription = stringResource(
        PlanetScreenAccessibility.viewportContentDescriptionRes(session.params.name),
        session.params.name.trim(),
    )
    val groundedLabel = stringResource(
        if (readoutSnapshot.grounded) R.string.planet_readout_grounded else R.string.planet_readout_airborne,
    )
    val positionReadout = stringResource(
        R.string.planet_readout_position,
        readoutSnapshot.x,
        readoutSnapshot.y,
        readoutSnapshot.z,
        groundedLabel,
    )
    RegisterPlanetSoftKeys(
        isTouchMode = inputModeManager.inputMode == InputMode.Touch,
        isInPip = isInPip,
        hudControlFocused = hudControlFocused,
        showLeaveConfirm = showLeaveConfirm,
        textInputFocused = host.worldInput.textInputFocused,
        onRequestViewportFocus = { requestViewportFocus(clearComposeFocus = true) },
        onReleaseViewportFocusToHud = { releaseViewportFocusToHud() },
        onRequestLeaveConfirm = { requestLeaveConfirm() },
    )

    val subtitleText = stringResource(
        R.string.planet_status_subtitle,
        session.displayName,
        session.params.seed,
        positionReadout,
    )

    Box(
        Modifier
            .fillMaxSize()
            .imePadding()
            .onFocusChanged { focusState ->
                if (!focusState.hasFocus) {
                    releaseAllMovementAxes()
                }
            }
            .linkpointFocusable(),
    ) {
        val initErrorDetail = rendererErrorDetail
        if (initErrorDetail != null) {
            val sectionSpacing = LocalLinkpointDensity.current.sectionSpacing
            ThemedCard(
                contentPadding = PaddingValues(
                    horizontal = resolveThemedCardHorizontalPadding(
                        look = LocalLinkpointLook.current,
                        defaultHorizontal = sectionSpacing,
                    ),
                    vertical = sectionSpacing,
                ),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = LocalLinkpointDensity.current.controlHorizontalPadding)
                    .testTag("planet_renderer_unavailable"),
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Text(
                        text = session.params.name,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = stringResource(R.string.render_fallback_filament_init_failed, initErrorDetail),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    ThemedFlowActionRow(
                        horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                        verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                    ) {
                        ThemedButton(
                            onClick = {
                                rendererErrorDetail = null
                                retryNonce += 1
                            },
                            variant = ThemedButtonVariant.PRIMARY,
                            modifier = Modifier.testTag("planet_retry"),
                        ) { Text(stringResource(UiComponentsR.string.action_retry)) }
                        ThemedButton(
                            onClick = { requestLeaveConfirm() },
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier.testTag("planet_fallback_leave"),
                        ) { Text(stringResource(R.string.world_planet_leave)) }
                    }
                }
            }
        } else {
            val sharedCapability = probedCapability
            if (sharedCapability != null) {
                PlanetViewportSurface(
                    host = host,
                    session = session,
                    renderSettings = renderSettings,
                    retryNonce = retryNonce,
                    isInPip = isInPip,
                    viewportDescription = viewportDescription,
                    sharedCapability = sharedCapability,
                    inputController = inputController,
                    onSurfaceViewChanged = { sv -> surfaceViewRef = sv },
                    onSurfaceViewReleased = { sv ->
                        if (surfaceViewRef === sv) {
                            surfaceViewRef = null
                        }
                    },
                    onActiveRendererChanged = { renderer -> activeRenderer = renderer },
                    onActiveRendererReleased = { renderer ->
                        if (activeRenderer === renderer) {
                            activeRenderer = null
                        }
                    },
                    onViewportTouchDown = { requestViewportFocus(clearComposeFocus = true) },
                    onInitError = { detail -> rendererErrorDetail = detail },
                )
            }
        }

        if (!isInPip) {
            HingeSafeModalFrame(
                modifier = Modifier.fillMaxSize(),
                fillWindowWhenUnconstrained = true,
                paneTestTag = "hinge_safe_planet_hud_pane",
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .safeAreaChromePadding()
                        .padding(LocalLinkpointDensity.current.cardPadding)
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Final)
                                waitForUpOrCancellation(pass = PointerEventPass.Final)
                                if (shouldRestoreViewportFocusAfterHudTouch(
                                        isTouchMode = inputModeManager.inputMode == InputMode.Touch,
                                        anyOverlayOpen = showLeaveConfirm,
                                        textInputFocused = host.worldInput.textInputFocused,
                                    )
                                ) {
                                    hudTouchRestoreNonce++
                                }
                            }
                        }
                        // ui-audio-quiet: Escape/Back returns focus from HUD controls to 3D viewport
                        .onPreviewKeyEvent { keyEvent ->
                            if (isHudReturnToViewportKey(keyEvent) &&
                                hudControlFocused &&
                                !showLeaveConfirm &&
                                !host.worldInput.textInputFocused
                            ) {
                                requestViewportFocus(clearComposeFocus = true)
                                true
                            } else {
                                false
                            }
                        }
                        .onFocusChanged { hudControlFocused = it.hasFocus },
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        ThemedHudSurface(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.World.PublicGlobe,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = session.params.name,
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = subtitleText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                ThemedButton(
                                    onClick = { requestLeaveConfirm() },
                                    variant = ThemedButtonVariant.OUTLINED,
                                    contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .focusRequester(primaryHudFocusRequester)
                                        .testTag("planet_leave"),
                                ) {
                                    Text(
                                        text = stringResource(R.string.planet_action_leave),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                        if (inputModeManager.inputMode != InputMode.Touch && !showLeaveConfirm) {
                            ViewportFocusModeHintPill(
                                hudFocused = hudControlFocused,
                                modifier = Modifier
                                    .padding(top = LocalLinkpointDensity.current.compactSpacing)
                                    .testTag("planet_viewport_focus_mode_hint"),
                            )
                        }
                    }

                    val flyStateDescription = stringResource(
                        if (fly) R.string.planet_fly_state_on else R.string.planet_fly_state_off,
                    )
                    val pillBorder = LocalLinkpointLook.current.borderStroke(color = look.outlinedButtonBorder)
                    val upperPillPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)

                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val effectiveScale = currentEffectiveFontScale()
                        val useTwoRowUpperDock = shouldUseTwoRowPlanetUpperDock(
                            containerWidth = maxWidth,
                            effectiveFontScale = effectiveScale,
                            fly = fly,
                        )

                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            val lookUpControl: @Composable (Modifier) -> Unit = { mod ->
                                PlanetHoldAction(
                                    label = stringResource(R.string.planet_action_look_up),
                                    contentDescription = stringResource(R.string.planet_action_look_up_cd),
                                    tag = "planet_look_up",
                                    shape = look.buttonShape,
                                    border = pillBorder,
                                    textStyle = MaterialTheme.typography.labelLarge,
                                    contentPadding = upperPillPadding,
                                    modifier = mod.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                                ) { held ->
                                    inputController.setLookUp(held)
                                }
                            }
                            val lookDownControl: @Composable (Modifier) -> Unit = { mod ->
                                PlanetHoldAction(
                                    label = stringResource(R.string.planet_action_look_down),
                                    contentDescription = stringResource(R.string.planet_action_look_down_cd),
                                    tag = "planet_look_down",
                                    shape = look.buttonShape,
                                    border = pillBorder,
                                    textStyle = MaterialTheme.typography.labelLarge,
                                    contentPadding = upperPillPadding,
                                    modifier = mod.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                                ) { held ->
                                    inputController.setLookDown(held)
                                }
                            }
                            val jumpControl: @Composable (Modifier) -> Unit = { mod ->
                                val jumpLabel = stringResource(
                                    if (fly) UiComponentsR.string.world_world_up else R.string.planet_action_jump,
                                )
                                PlanetHoldAction(
                                    label = jumpLabel,
                                    contentDescription = jumpLabel,
                                    tag = "planet_jump",
                                    shape = look.buttonShape,
                                    border = pillBorder,
                                    textStyle = MaterialTheme.typography.labelLarge,
                                    contentPadding = upperPillPadding,
                                    modifier = mod.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                                ) { held ->
                                    if (fly) {
                                        inputController.setAscend(held)
                                    } else {
                                        if (held) {
                                            inputController.triggerJump()
                                        }
                                        inputController.setAscend(false)
                                    }
                                }
                            }
                            val descendControl: @Composable (Modifier) -> Unit = { mod ->
                                val descendLabel = stringResource(FeatureWorldToolsR.string.world_world_down)
                                PlanetHoldAction(
                                    label = descendLabel,
                                    contentDescription = descendLabel,
                                    tag = "planet_descend",
                                    shape = look.buttonShape,
                                    border = pillBorder,
                                    textStyle = MaterialTheme.typography.labelLarge,
                                    contentPadding = upperPillPadding,
                                    modifier = mod.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                                ) { held ->
                                    inputController.setDescend(held)
                                }
                            }
                            val flyControl: @Composable (Modifier) -> Unit = { mod ->
                                fun setFlyMode(nextFly: Boolean) {
                                    performHaptic(if (nextFly) HapticEffect.TOGGLE_ON else HapticEffect.TOGGLE_OFF)
                                    fly = nextFly
                                    inputController.setFly(nextFly)
                                }
                                ThemedButton(
                                    onClick = { setFlyMode(!fly) },
                                    variant = if (fly) ThemedButtonVariant.TONAL else ThemedButtonVariant.OUTLINED,
                                    contentPadding = upperPillPadding,
                                    modifier = mod
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .semantics(mergeDescendants = true) {
                                            role = Role.Switch
                                            stateDescription = flyStateDescription
                                            toggleableState = ToggleableState(fly)
                                        }
                                        .testTag("planet_fly"),
                                ) {
                                    Text(
                                        text = stringResource(
                                            if (fly) R.string.planet_action_fly_active else R.string.planet_action_fly,
                                        ),
                                        style = MaterialTheme.typography.labelLarge,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }

                            if (useTwoRowUpperDock) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                ) {
                                    lookUpControl(Modifier.weight(1f))
                                    lookDownControl(Modifier.weight(1f))
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                ) {
                                    jumpControl(Modifier.weight(1f))
                                    if (fly) {
                                        descendControl(Modifier.weight(1f))
                                    }
                                    flyControl(Modifier.weight(1f))
                                }
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                ) {
                                    lookUpControl(Modifier.weight(1f))
                                    lookDownControl(Modifier.weight(1f))
                                    jumpControl(Modifier.weight(1f))
                                    if (fly) {
                                        descendControl(Modifier.weight(1f))
                                    }
                                    flyControl(Modifier.weight(1f))
                                }
                            }

                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.Bottom,
                                ) {
                                    // Left thumb cluster: 2x2 grid for Turn (top) and Strafe (bottom)
                                    Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                                            PlanetHoldAction(
                                                label = "⟲",
                                                contentDescription = stringResource(R.string.planet_action_turn_left_cd),
                                                tag = "planet_turn_left",
                                                shape = look.panelShape,
                                                border = pillBorder,
                                                modifier = Modifier.defaultMinSize(minWidth = 56.dp, minHeight = 56.dp),
                                            ) { held ->
                                                inputController.setTurnLeft(held)
                                            }
                                            PlanetHoldAction(
                                                label = "⟳",
                                                contentDescription = stringResource(R.string.planet_action_turn_right_cd),
                                                tag = "planet_turn_right",
                                                shape = look.panelShape,
                                                border = pillBorder,
                                                modifier = Modifier.defaultMinSize(minWidth = 56.dp, minHeight = 56.dp),
                                            ) { held ->
                                                inputController.setTurnRight(held)
                                            }
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                                            PlanetHoldAction(
                                                label = "◀",
                                                contentDescription = stringResource(R.string.planet_action_strafe_left_cd),
                                                tag = "planet_strafe_left",
                                                shape = look.panelShape,
                                                border = pillBorder,
                                                modifier = Modifier.defaultMinSize(minWidth = 56.dp, minHeight = 56.dp),
                                            ) { held ->
                                                inputController.setStrafeLeft(held)
                                            }
                                            PlanetHoldAction(
                                                label = "▶",
                                                contentDescription = stringResource(R.string.planet_action_strafe_right_cd),
                                                tag = "planet_strafe_right",
                                                shape = look.panelShape,
                                                border = pillBorder,
                                                modifier = Modifier.defaultMinSize(minWidth = 56.dp, minHeight = 56.dp),
                                            ) { held ->
                                                inputController.setStrafeRight(held)
                                            }
                                        }
                                    }

                                    // Right thumb cluster: vertical stack for Forward and Back
                                    Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                                        PlanetHoldAction(
                                            label = "▲",
                                            contentDescription = stringResource(R.string.planet_action_forward_cd),
                                            tag = "planet_forward",
                                            shape = look.panelShape,
                                            border = pillBorder,
                                            modifier = Modifier.defaultMinSize(minWidth = 56.dp, minHeight = 56.dp),
                                        ) { held ->
                                            inputController.setForward(held)
                                        }
                                        PlanetHoldAction(
                                            label = "▼",
                                            contentDescription = stringResource(R.string.planet_action_backward_cd),
                                            tag = "planet_back",
                                            shape = look.panelShape,
                                            border = pillBorder,
                                            modifier = Modifier.defaultMinSize(minWidth = 56.dp, minHeight = 56.dp),
                                        ) { held ->
                                            inputController.setBackward(held)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showLeaveConfirm) {
        ConfirmDestructiveDialog(
            title = stringResource(R.string.world_planet_leave_confirm_title),
            message = stringResource(R.string.world_planet_leave_confirm_message, session.params.name),
            confirmLabel = stringResource(R.string.world_planet_leave),
            onConfirm = {
                showLeaveConfirm = false
                host.leaveWorld()
            },
            onDismiss = { showLeaveConfirm = false },
            confirmTestTag = "planet_leave_confirm",
            dismissTestTag = "planet_leave_dismiss",
        )
    }
}

/**
 * Focusable [SurfaceView] for [PlanetScreen] that restores 3D viewport focus on touch down
 * while implementing [performClick] for Android accessibility compliance.
 */
internal class PlanetSurfaceView(
    context: Context,
) : SurfaceView(context) {
    var onViewportTouchDown: (() -> Unit)? = null

    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                onViewportTouchDown?.invoke()
                return true
            }

            MotionEvent.ACTION_UP -> {
                performClick()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean = super.performClick()
}

/**
 * Accessible themed press-and-hold movement control backed by [ThemedHoldActionButton],
 * with localized state descriptions, haptic feedback, and safe coroutine cleanup on disposal.
 */
@Composable
private fun PlanetHoldAction(
    label: String,
    contentDescription: String,
    tag: String,
    shape: Shape,
    border: BorderStroke?,
    modifier: Modifier = Modifier,
    textStyle: TextStyle = MaterialTheme.typography.titleMedium,
    contentPadding: PaddingValues = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
    onHeld: (Boolean) -> Unit,
) {
    val look = LocalLinkpointLook.current
    val scope = rememberCoroutineScope()
    val performHaptic = rememberHapticPerformer()
    var held by remember { mutableStateOf(false) }
    var tapPulseJob by remember { mutableStateOf<Job?>(null) }
    val latestOnHeld by rememberUpdatedState(onHeld)
    val stateDesc = stringResource(
        if (held) R.string.planet_hold_state_held else R.string.planet_hold_state_released,
    )

    DisposableEffect(tag) {
        onDispose {
            tapPulseJob?.cancel()
            tapPulseJob = null
            if (held) {
                held = false
                latestOnHeld(false)
            }
        }
    }

    ThemedHoldActionButton(
        active = held,
        onHoldStart = {
            tapPulseJob?.cancel()
            performHaptic(HapticEffect.MOVEMENT_PRESS)
            held = true
            latestOnHeld(true)
        },
        onHoldEnd = {
            tapPulseJob?.cancel()
            held = false
            latestOnHeld(false)
        },
        onAccessibleActivate = {
            tapPulseJob?.cancel()
            performHaptic(HapticEffect.MOVEMENT_PRESS)
            held = true
            latestOnHeld(true)
            tapPulseJob = scope.launch {
                try {
                    delay(HOLD_PAD_TAP_PULSE_MS)
                } finally {
                    held = false
                    latestOnHeld(false)
                }
            }
        },
        contentDescription = contentDescription,
        stateDescription = stateDesc,
        shape = shape,
        border = border,
        tonalElevation = look.cardTonalElevation,
        pointerInputKey = tag,
        modifier = modifier.testTag(tag),
    ) {
        Text(
            text = label,
            style = textStyle,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(contentPadding),
        )
    }
}

@Composable
internal fun PlanetViewportSurface(
    host: ViewerHost,
    session: WorldSession,
    renderSettings: PlanetRenderSettings,
    retryNonce: Int,
    isInPip: Boolean,
    viewportDescription: String,
    sharedCapability: Triple<Int, Int, VulkanCapabilityInfo>,
    inputController: PlanetInputController,
    onSurfaceViewChanged: (SurfaceView) -> Unit,
    onSurfaceViewReleased: (SurfaceView) -> Unit,
    onActiveRendererChanged: (PlanetRenderSurface) -> Unit,
    onActiveRendererReleased: (PlanetRenderSurface) -> Unit,
    onViewportTouchDown: () -> Unit,
    onInitError: (String) -> Unit,
    rendererFactory: ((Context, WorldSession, PlanetRenderSettings) -> PlanetRenderSurface)? = null,
) {
    val (probedGlesMajor, probedGlesMinor, probedVulkanCapability) = sharedCapability
    key(session, renderSettings.renderEngineBackend, renderSettings.filamentGraphicsApi, retryNonce) {
        AndroidView(
            factory = { ctx ->
                PlanetSurfaceView(ctx).also { sv ->
                    onSurfaceViewChanged(sv)
                    sv.onViewportTouchDown = onViewportTouchDown
                    sv.contentDescription = viewportDescription
                    sv.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                    try {
                        val (resolvedGlesMajor, resolvedGlesMinor) = if (probedGlesMajor > 0) {
                            probedGlesMajor to probedGlesMinor
                        } else {
                            RenderBackendProbe.detectDeviceGlEsVersion(ctx)
                        }
                        val preFlight = evaluatePlanetPreFlight(
                            vulkanCapability = probedVulkanCapability,
                            glesMajor = resolvedGlesMajor,
                            glesMinor = resolvedGlesMinor,
                            requestedBackend = renderSettings.renderEngineBackend,
                            filamentApiPreference = renderSettings.filamentGraphicsApi,
                            filamentInitError = null,
                        )
                        if (rendererFactory == null && preFlight.isFilamentSupported) {
                            NativeGraphicsLoader.ensureInitialized(host.bugReporter)
                        }
                        val _ = host.prepareForOverlayRenderEngine(
                            deviceTier = host.deviceTier,
                            profile = host.memoryBudgetProfile,
                        )
                        val renderer = if (rendererFactory != null) {
                            rendererFactory(ctx, session, renderSettings)
                        } else {
                            RenderBackendProbe.createPlanetRendererWithFallback(
                                context = ctx,
                                session = session,
                                settings = renderSettings,
                                deviceTier = host.deviceTier,
                                memoryBudgetProfile = host.memoryBudgetProfile,
                                detectedGlesMajor = resolvedGlesMajor,
                                detectedGlesMinor = resolvedGlesMinor,
                                detectedVulkanCapability = probedVulkanCapability,
                            ) { inputController.consumeForTick() }.first
                        }
                        renderer.updatePictureInPictureMode(isInPip)
                        host.registerActiveRenderEngine(renderer)
                        renderer.attachSurface(sv)
                        sv.tag = renderer
                        onActiveRendererChanged(renderer)
                    } catch (t: Throwable) {
                        val _ = host.bugReporter.captureException(
                            throwable = t,
                            severity = BugReportSeverity.RENDERER_ERROR,
                            title = "PlanetRenderer init failed",
                        )
                        onInitError(
                            t.toUserFacingError(
                                context = sv.context,
                                logTag = "PlanetScreen",
                            ),
                        )
                    }
                }
            },
            update = { sv ->
                sv.contentDescription = viewportDescription
                (sv.tag as? PlanetRenderSurface)?.updateDisplay(sv.display)
            },
            onRelease = { sv ->
                onSurfaceViewReleased(sv)
                sv.onViewportTouchDown = null
                val renderer = sv.tag as? PlanetRenderSurface
                if (renderer != null) {
                    onActiveRendererReleased(renderer)
                    sv.holder.removeCallback(renderer)
                    sv.tag = null
                    host.unregisterActiveRenderEngine(renderer)
                    renderer.destroy()
                }
            },
            modifier = Modifier
                .fillMaxSize()
                .semantics {
                    contentDescription = viewportDescription
                }
                .testTag("planet_surface"),
        )
    }
}

internal fun shouldReleasePlanetViewportFocusOnBack(
    isTouchMode: Boolean,
    hudControlFocused: Boolean,
    showLeaveConfirm: Boolean,
    textInputFocused: Boolean,
): Boolean = !isTouchMode && !hudControlFocused && !showLeaveConfirm && !textInputFocused

internal fun invokePlanetBackAction(
    isTouchMode: Boolean,
    hudControlFocused: Boolean,
    showLeaveConfirm: Boolean,
    textInputFocused: Boolean,
    onReleaseViewportFocusToHud: () -> Unit,
    onRequestLeaveConfirm: () -> Unit,
) {
    if (shouldReleasePlanetViewportFocusOnBack(
            isTouchMode = isTouchMode,
            hudControlFocused = hudControlFocused,
            showLeaveConfirm = showLeaveConfirm,
            textInputFocused = textInputFocused,
        )
    ) {
        onReleaseViewportFocusToHud()
    } else {
        onRequestLeaveConfirm()
    }
}

@Composable
internal fun RegisterPlanetSoftKeys(
    isTouchMode: Boolean,
    isInPip: Boolean,
    hudControlFocused: Boolean,
    showLeaveConfirm: Boolean,
    textInputFocused: Boolean,
    onRequestViewportFocus: () -> Unit,
    onReleaseViewportFocusToHud: () -> Unit,
    onRequestLeaveConfirm: () -> Unit,
) {
    val planetSoftKeyHudLabel = stringResource(R.string.world_soft_key_hud)
    val planetSoftKeyMoveLabel = stringResource(R.string.world_soft_key_move)
    val planetSoftKeySelectLabel = stringResource(FeatureWorldToolsR.string.shell_soft_key_select)
    val planetSoftKeyBackLabel = stringResource(R.string.shell_soft_key_back)

    RegisterSoftKeys(
        left = if (hudControlFocused) {
            SoftKeyAction(
                label = planetSoftKeyMoveLabel,
                onInvoke = onRequestViewportFocus,
            )
        } else {
            SoftKeyAction(
                label = planetSoftKeyHudLabel,
                onInvoke = onReleaseViewportFocusToHud,
            )
        },
        center = SoftKeyAction(
            label = planetSoftKeySelectLabel,
            legendOnly = true,
        ),
        right = SoftKeyAction(
            label = planetSoftKeyBackLabel,
            allowDuringTextInput = true,
            onInvoke = {
                invokePlanetBackAction(
                    isTouchMode = isTouchMode,
                    hudControlFocused = hudControlFocused,
                    showLeaveConfirm = showLeaveConfirm,
                    textInputFocused = textInputFocused,
                    onReleaseViewportFocusToHud = onReleaseViewportFocusToHud,
                    onRequestLeaveConfirm = onRequestLeaveConfirm,
                )
            },
        ),
        enabled = shouldEnablePlanetSoftKeys(
            isInPip = isInPip,
            showLeaveConfirm = showLeaveConfirm,
            textInputFocused = textInputFocused,
        ),
    )
}
