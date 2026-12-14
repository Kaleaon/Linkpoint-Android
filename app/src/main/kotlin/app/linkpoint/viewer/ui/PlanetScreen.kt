package app.linkpoint.viewer.ui

import android.view.SurfaceView
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.linkpoint.core.diagnostics.BugReportSeverity
import app.linkpoint.core.worlds.MoveInput
import app.linkpoint.core.worlds.WorldSession
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.input.InputAxesState
import app.linkpoint.viewer.input.InputConfig
import app.linkpoint.viewer.input.WorldAction
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedHoldActionButton
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.linkpointFocusable
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.world.FilamentRuntimeState
import app.linkpoint.viewer.world.PlanetRenderer
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference

internal data class PlanetPadDescriptor(
    val glyph: String,
    val contentDescription: String,
    val tag: String,
)

/**
 * Pure, JVM-testable accessibility semantics and keyboard movement helper for [PlanetScreen]
 * (WCAG 2.2 SC 1.1.1, SC 1.4.4, SC 2.1.1, SC 2.4.7, SC 4.1.2).
 */
internal object PlanetScreenAccessibility {
    const val TURN_YAW_RATE_RAD_PER_SEC: Double = 1.8
    const val LOOK_PITCH_RATE_RAD_PER_SEC: Double = 1.2
    const val FLY_LABEL: String = "Fly"
    const val FLY_STATE_ON: String = "Flying on"
    const val FLY_STATE_OFF: String = "Flying off"

    val TURN_LEFT_PAD = PlanetPadDescriptor("⟲", "Turn left", "planet_turn_left")
    val TURN_RIGHT_PAD = PlanetPadDescriptor("⟳", "Turn right", "planet_turn_right")
    val LOOK_UP_PAD = PlanetPadDescriptor("Look ↑", "Look up", "planet_look_up")
    val LOOK_DOWN_PAD = PlanetPadDescriptor("Look ↓", "Look down", "planet_look_down")
    val STRAFE_LEFT_PAD = PlanetPadDescriptor("◀", "Strafe left", "planet_strafe_left")
    val STRAFE_RIGHT_PAD = PlanetPadDescriptor("▶", "Strafe right", "planet_strafe_right")
    val MOVE_FORWARD_PAD = PlanetPadDescriptor("▲", "Move forward", "planet_forward")
    val MOVE_BACKWARD_PAD = PlanetPadDescriptor("▼", "Move backward", "planet_back")

    val MOVEMENT_PADS: List<PlanetPadDescriptor> = listOf(
        TURN_LEFT_PAD,
        TURN_RIGHT_PAD,
        LOOK_UP_PAD,
        LOOK_DOWN_PAD,
        STRAFE_LEFT_PAD,
        STRAFE_RIGHT_PAD,
        MOVE_FORWARD_PAD,
        MOVE_BACKWARD_PAD,
    )

    private val PASSTHROUGH_KEYS: Set<Key> = setOf(
        Key.Tab,
        Key.Escape,
        Key.Enter,
        Key.NumPadEnter,
        Key.DirectionCenter,
    )

    private val MOVEMENT_KEYS: Set<Key> = setOf(
        Key.W,
        Key.S,
        Key.A,
        Key.D,
        Key.DirectionUp,
        Key.DirectionDown,
        Key.DirectionLeft,
        Key.DirectionRight,
        Key.Spacebar,
    )

    fun viewportContentDescription(planetName: String): String {
        val trimmed = planetName.trim()
        return if (trimmed.isNotEmpty()) {
            "3D planet viewport: $trimmed"
        } else {
            "3D planet viewport"
        }
    }

    fun flyStateDescription(flying: Boolean): String = if (flying) FLY_STATE_ON else FLY_STATE_OFF

    fun buildFlyToggleSemantics(flying: Boolean): SemanticsPropertyReceiver.() -> Unit = {
        role = Role.Switch
        contentDescription = FLY_LABEL
        stateDescription = flyStateDescription(flying)
        toggleableState = ToggleableState(flying)
    }

    fun releaseHeldAxes(input: MoveInput): MoveInput = input.copy(
        strafe = 0.0,
        forward = 0.0,
        yawRate = 0.0,
        pitchRate = 0.0,
        jump = false,
        descend = false,
    )

    private fun applyPressedKeys(current: MoveInput, pressedKeys: Set<Key>): MoveInput {
        val forwardPressed = Key.W in pressedKeys || Key.DirectionUp in pressedKeys
        val backwardPressed = Key.S in pressedKeys || Key.DirectionDown in pressedKeys
        val forward = when {
            forwardPressed && !backwardPressed -> 1.0
            backwardPressed && !forwardPressed -> -1.0
            else -> 0.0
        }

        val strafeLeftPressed = Key.A in pressedKeys
        val strafeRightPressed = Key.D in pressedKeys
        val strafe = when {
            strafeRightPressed && !strafeLeftPressed -> 1.0
            strafeLeftPressed && !strafeRightPressed -> -1.0
            else -> 0.0
        }

        val turnLeftPressed = Key.DirectionLeft in pressedKeys
        val turnRightPressed = Key.DirectionRight in pressedKeys
        val yawRate = when {
            turnLeftPressed && !turnRightPressed -> TURN_YAW_RATE_RAD_PER_SEC
            turnRightPressed && !turnLeftPressed -> -TURN_YAW_RATE_RAD_PER_SEC
            else -> 0.0
        }

        val jump = Key.Spacebar in pressedKeys
        return current.copy(
            strafe = strafe,
            forward = forward,
            yawRate = yawRate,
            jump = jump,
        )
    }

    /**
     * Handles hardware keyboard movement on [PlanetScreen]:
     * - Maps `W`/`A`/`S`/`D`, arrow keys, `Space`, and `F` on key down/up into [MoveInput].
     * - Passes `Tab` (including `Shift+Tab`), `Escape`, modifier chords, and focused-button
     *   activation keys (`Enter`, `NumPadEnter`, `DirectionCenter`, and `Spacebar` when
     *   [childControlFocused] is `true`) through unchanged (`false`).
     */
    fun handleKeyEvent(
        key: Key,
        type: KeyEventType,
        pressedKeys: MutableSet<Key>,
        currentInput: MoveInput,
        childControlFocused: Boolean = false,
        hasSystemModifier: Boolean = false,
        onInputUpdated: (MoveInput) -> Unit,
        onFlyToggled: (Boolean) -> Unit,
    ): Boolean {
        if (hasSystemModifier || key in PASSTHROUGH_KEYS) {
            return false
        }
        if (key == Key.Spacebar && childControlFocused && Key.Spacebar !in pressedKeys) {
            return false
        }

        if (key == Key.F) {
            return when (type) {
                KeyEventType.KeyDown -> {
                    if (Key.F !in pressedKeys) {
                        pressedKeys += Key.F
                        val nextFly = !currentInput.fly
                        onFlyToggled(nextFly)
                        onInputUpdated(
                            currentInput.copy(
                                fly = nextFly,
                                descend = if (nextFly) currentInput.descend else false,
                            ),
                        )
                    }
                    true
                }

                KeyEventType.KeyUp -> {
                    val wasPressed = Key.F in pressedKeys
                    pressedKeys -= Key.F
                    wasPressed
                }

                else -> false
            }
        }

        if (key !in MOVEMENT_KEYS) {
            return false
        }

        return when (type) {
            KeyEventType.KeyDown -> {
                pressedKeys += key
                onInputUpdated(applyPressedKeys(currentInput, pressedKeys))
                true
            }

            KeyEventType.KeyUp -> {
                if (key !in pressedKeys) {
                    false
                } else {
                    pressedKeys -= key
                    onInputUpdated(applyPressedKeys(currentInput, pressedKeys))
                    true
                }
            }

            else -> false
        }
    }
}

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
 * Compose keyboard shortcuts, and hardware [InputAxesState] from `host.worldInput`.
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
    private var keyboardInput = MoveInput.NONE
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
            keyboardInput = keyboardInput.copy(fly = false, descend = false)
        } else {
            keyboardInput = keyboardInput.copy(fly = true)
        }
    }

    /** Latch a single-tick jump impulse consumed by [consumeForTick] without spawning threads. */
    fun triggerJump() = updateLocked {
        pendingJump = true
    }

    fun updateKeyboardInput(input: MoveInput) = updateLocked {
        keyboardInput = input
    }

    fun currentKeyboardInput(): MoveInput = synchronized(lock) {
        keyboardInput.copy(fly = flyEnabled)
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
        keyboardInput = PlanetScreenAccessibility.releaseHeldAxes(keyboardInput)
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
            keyboardInput = MoveInput.NONE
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
        val forward = (touchForward + keyboardInput.forward + hardwareAxes.moveForward.toDouble()).coerceIn(-1.0, 1.0)
        val strafe = (touchStrafe + keyboardInput.strafe - hardwareAxes.moveStrafe.toDouble()).coerceIn(-1.0, 1.0)
        val yawRate = touchYawRate +
            keyboardInput.yawRate +
            hardwareAxes.turnYaw.toDouble() * inputConfig.turnSpeedRadPerSec.toDouble() -
            hardwareAxes.lookYaw.toDouble() * PLANET_LOOK_YAW_RATE_RAD_PER_SEC
        val pitchRate = touchPitchRate +
            keyboardInput.pitchRate +
            hardwareAxes.lookPitch.toDouble() * PLANET_LOOK_PITCH_RATE_RAD_PER_SEC
        val jump = (includeJumpLatch && pendingJump) || ascendHeld || keyboardInput.jump || hardwareAxes.moveUp > 0.5f
        val descend = descendHeld || keyboardInput.descend || hardwareAxes.moveUp < -0.5f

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
    val inputController = remember(session) { PlanetInputController() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val pressedKeys = remember { mutableSetOf<Key>() }
    val windowInfo = LocalWindowInfo.current
    var fly by rememberSaveable { mutableStateOf(false) }
    var childControlFocused by remember { mutableStateOf(false) }
    var hudControlFocused by remember { mutableStateOf(false) }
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
    var rendererErrorDetail by remember {
        mutableStateOf(
            FilamentRuntimeState.initError?.let { err ->
                err.message?.trim()?.takeIf { it.isNotEmpty() }?.take(120) ?: err::class.java.simpleName
            },
        )
    }

    LaunchedEffect(session, fly) {
        inputController.setFly(fly)
    }

    val latestShowLeaveConfirm by rememberUpdatedState(showLeaveConfirm)

    fun requestLeaveConfirm() {
        pressedKeys.clear()
        host.worldInput.clearHeld()
        inputController.resetForPause()
        showLeaveConfirm = true
    }

    BackHandler(enabled = !showLeaveConfirm) {
        requestLeaveConfirm()
    }

    LaunchedEffect(hudControlFocused) {
        host.worldInput.viewportFocused = !hudControlFocused
    }

    LaunchedEffect(showLeaveConfirm) {
        host.worldInput.overlayOpen = showLeaveConfirm
        if (showLeaveConfirm) {
            pressedKeys.clear()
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
                    pressedKeys.clear()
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
            pressedKeys.clear()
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
            if (action == WorldAction.JUMP_FLY_UP && !fly) {
                inputController.triggerJump()
            }
        }
    }

    fun releaseAllMovementAxes() {
        pressedKeys.clear()
        host.worldInput.clearHeld()
        inputController.releaseHeldAxes()
    }

    DisposableEffect(session) {
        onDispose {
            pressedKeys.clear()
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

    val viewportDescription = PlanetScreenAccessibility.viewportContentDescription(session.params.name)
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
    val subtitleText = stringResource(
        R.string.planet_status_subtitle,
        session.displayName,
        session.params.seed,
        positionReadout,
    )

    Box(
        Modifier
            .fillMaxSize()
            .onFocusChanged { focusState ->
                childControlFocused = focusState.hasFocus && !focusState.isFocused
                if (!focusState.hasFocus) {
                    releaseAllMovementAxes()
                }
            }
            .linkpointFocusable()
            .onKeyEvent { event ->
                PlanetScreenAccessibility.handleKeyEvent(
                    key = event.key,
                    type = event.type,
                    pressedKeys = pressedKeys,
                    currentInput = inputController.currentKeyboardInput(),
                    childControlFocused = childControlFocused,
                    hasSystemModifier = event.isCtrlPressed || event.isAltPressed || event.isMetaPressed,
                    onInputUpdated = { nextInput -> inputController.updateKeyboardInput(nextInput) },
                    onFlyToggled = { nextFly ->
                        fly = nextFly
                        inputController.setFly(nextFly)
                    },
                )
            },
    ) {
        val initErrorDetail = rendererErrorDetail
        if (initErrorDetail != null) {
            Surface(
                shape = look.panelShape,
                tonalElevation = 2.dp,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 24.dp)
                    .testTag("planet_renderer_unavailable"),
            ) {
                Text(
                    text = stringResource(R.string.render_fallback_filament_init_failed, initErrorDetail),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(16.dp),
                )
            }
        } else {
            AndroidView(
                factory = { ctx ->
                    SurfaceView(ctx).also { sv ->
                        sv.contentDescription = viewportDescription
                        sv.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                        try {
                            val renderer = PlanetRenderer(ctx, session) { inputController.consumeForTick() }
                            sv.holder.addCallback(renderer)
                            sv.tag = renderer
                        } catch (t: Throwable) {
                            val _ = host.bugReporter.captureException(
                                throwable = t,
                                severity = BugReportSeverity.RENDERER_ERROR,
                                title = "PlanetRenderer init failed",
                            )
                            rendererErrorDetail = t.message?.trim()?.takeIf { it.isNotEmpty() }?.take(120)
                                ?: t::class.java.simpleName
                        }
                    }
                },
                update = { sv ->
                    sv.contentDescription = viewportDescription
                },
                onRelease = { sv ->
                    val renderer = sv.tag as? PlanetRenderer
                    if (renderer != null) {
                        sv.holder.removeCallback(renderer)
                        sv.tag = null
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

        if (!isInPip) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .systemBarsPadding()
                    .padding(12.dp)
                    .onFocusChanged { hudControlFocused = it.hasFocus },
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                ThemedHudSurface(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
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
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("planet_leave"),
                        ) {
                            Text(
                                text = stringResource(R.string.planet_action_leave),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }

                val flyStateDesc = stringResource(
                    if (fly) R.string.planet_fly_state_on else R.string.planet_fly_state_off,
                )
                val pillBorder = BorderStroke(look.controlBorderWidth, look.outlinedButtonBorder)
                val upperPillPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)

                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val fontScale = LocalDensity.current.fontScale
                    val useTwoRowUpperDock = maxWidth < 400.dp && fontScale >= 1.4f

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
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
                                if (fly) R.string.world_world_up else R.string.planet_action_jump,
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
                            val descendLabel = stringResource(R.string.world_world_down)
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
                                        stateDescription = flyStateDesc
                                        toggleableState = ToggleableState(fly)
                                    }
                                    .toggleable(
                                        value = fly,
                                        role = Role.Switch,
                                        onValueChange = { nextFly -> setFlyMode(nextFly) },
                                    )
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
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                lookUpControl(Modifier.weight(1f))
                                lookDownControl(Modifier.weight(1f))
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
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

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Bottom,
                        ) {
                            // Left thumb cluster: 2x2 grid for Turn (top) and Strafe (bottom)
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
        tonalElevation = 4.dp,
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
