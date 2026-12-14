package app.linkpoint.viewer.ui

import android.view.SurfaceView
import android.view.View
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.linkpoint.core.diagnostics.BugReportSeverity
import app.linkpoint.core.worlds.MoveInput
import app.linkpoint.core.worlds.WorldSession
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedHoldActionButton
import app.linkpoint.viewer.ui.components.linkpointFocusable
import app.linkpoint.viewer.world.FilamentRuntimeState
import app.linkpoint.viewer.world.PlanetRenderer
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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

/**
 * B0 manifold planet screen. Controls are plain hold/tap pads (no
 * long-press or gesture-only input — Joe's phone has neither to spare).
 * Movement intent is written into an [AtomicReference] the renderer reads
 * each frame; the session itself is f64 world space (see WorldSession).
 */
@Composable
fun PlanetScreen(host: ViewerHost, session: WorldSession) {
    val inputRef = remember { AtomicReference(MoveInput.NONE) }
    val pressedKeys = remember { mutableSetOf<Key>() }
    val windowInfo = LocalWindowInfo.current
    var fly by remember { mutableStateOf(false) }
    var childControlFocused by remember { mutableStateOf(false) }
    var readout by remember { mutableStateOf("") }
    var rendererErrorDetail by remember {
        mutableStateOf(
            FilamentRuntimeState.initError?.let { err ->
                err.message?.trim()?.takeIf { it.isNotEmpty() }?.take(120) ?: err::class.java.simpleName
            },
        )
    }

    fun update(transform: (MoveInput) -> MoveInput) {
        inputRef.updateAndGet(transform)
    }

    fun releaseAllMovementAxes() {
        pressedKeys.clear()
        update { PlanetScreenAccessibility.releaseHeldAxes(it) }
    }

    DisposableEffect(session) {
        onDispose {
            pressedKeys.clear()
            inputRef.set(MoveInput.NONE)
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
            readout = "%.1f, %.1f, %.1f m · %s".format(
                st.position.x,
                st.position.y,
                st.position.z,
                if (st.grounded) "grounded" else "airborne",
            )
            delay(250)
        }
    }

    val viewportDescription = PlanetScreenAccessibility.viewportContentDescription(session.params.name)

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
                    currentInput = inputRef.get(),
                    childControlFocused = childControlFocused,
                    hasSystemModifier = event.isCtrlPressed || event.isAltPressed || event.isMetaPressed,
                    onInputUpdated = { nextInput -> inputRef.set(nextInput) },
                    onFlyToggled = { nextFly -> fly = nextFly },
                )
            },
    ) {
        val initErrorDetail = rendererErrorDetail
        if (initErrorDetail != null) {
            Surface(
                shape = MaterialTheme.shapes.medium,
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
                            val renderer = PlanetRenderer(ctx, session) { inputRef.get() }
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
                        renderer.destroy()
                        sv.tag = null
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

        Column(
            Modifier.fillMaxSize().systemBarsPadding().padding(12.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Surface(shape = MaterialTheme.shapes.medium, tonalElevation = 3.dp) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(session.params.name, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "${session.displayName} · seed ${session.params.seed} · $readout",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    ThemedButton(
                        onClick = { host.leaveWorld() },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier.testTag("planet_leave"),
                    ) { Text("Leave") }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    // Left cluster: turn + strafe
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val turnLeft = PlanetScreenAccessibility.TURN_LEFT_PAD
                        HoldPad(turnLeft.glyph, turnLeft.contentDescription, turnLeft.tag) { held ->
                            update {
                                it.copy(yawRate = if (held) PlanetScreenAccessibility.TURN_YAW_RATE_RAD_PER_SEC else 0.0)
                            }
                        }
                        val turnRight = PlanetScreenAccessibility.TURN_RIGHT_PAD
                        HoldPad(turnRight.glyph, turnRight.contentDescription, turnRight.tag) { held ->
                            update {
                                it.copy(
                                    yawRate = if (held) -PlanetScreenAccessibility.TURN_YAW_RATE_RAD_PER_SEC else 0.0,
                                )
                            }
                        }
                    }
                    // Right cluster: look + jump/fly
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val lookUp = PlanetScreenAccessibility.LOOK_UP_PAD
                        HoldPad(lookUp.glyph, lookUp.contentDescription, lookUp.tag) { held ->
                            update {
                                it.copy(
                                    pitchRate = if (held) PlanetScreenAccessibility.LOOK_PITCH_RATE_RAD_PER_SEC else 0.0,
                                )
                            }
                        }
                        val lookDown = PlanetScreenAccessibility.LOOK_DOWN_PAD
                        HoldPad(lookDown.glyph, lookDown.contentDescription, lookDown.tag) { held ->
                            update {
                                it.copy(
                                    pitchRate = if (held) {
                                        -PlanetScreenAccessibility.LOOK_PITCH_RATE_RAD_PER_SEC
                                    } else {
                                        0.0
                                    },
                                )
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val strafeLeft = PlanetScreenAccessibility.STRAFE_LEFT_PAD
                        HoldPad(strafeLeft.glyph, strafeLeft.contentDescription, strafeLeft.tag) { held ->
                            update { it.copy(strafe = if (held) -1.0 else 0.0) }
                        }
                        val strafeRight = PlanetScreenAccessibility.STRAFE_RIGHT_PAD
                        HoldPad(strafeRight.glyph, strafeRight.contentDescription, strafeRight.tag) { held ->
                            update { it.copy(strafe = if (held) 1.0 else 0.0) }
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            val jumpLabel = stringResource(if (fly) R.string.world_world_up else R.string.world_world_jump)
                            HoldPad(jumpLabel, jumpLabel, "planet_jump") { held ->
                                update { it.copy(jump = held) }
                            }
                            if (fly) {
                                val descendLabel = stringResource(R.string.world_world_down)
                                HoldPad(descendLabel, descendLabel, "planet_descend") { held ->
                                    update { it.copy(descend = held) }
                                }
                            }
                        }
                        ThemedButton(
                            onClick = {},
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 76.dp, minHeight = 56.dp)
                                .semantics(
                                    mergeDescendants = true,
                                    properties = PlanetScreenAccessibility.buildFlyToggleSemantics(fly),
                                )
                                .toggleable(
                                    value = fly,
                                    role = Role.Switch,
                                    onValueChange = { nextFly ->
                                        fly = nextFly
                                        update { it.copy(fly = nextFly, descend = if (nextFly) it.descend else false) }
                                    },
                                )
                                .testTag("planet_fly"),
                        ) { Text(if (fly) "Fly ✓" else "Fly") }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val forward = PlanetScreenAccessibility.MOVE_FORWARD_PAD
                        HoldPad(forward.glyph, forward.contentDescription, forward.tag) { held ->
                            update { it.copy(forward = if (held) 1.0 else 0.0) }
                        }
                        val backward = PlanetScreenAccessibility.MOVE_BACKWARD_PAD
                        HoldPad(backward.glyph, backward.contentDescription, backward.tag) { held ->
                            update { it.copy(forward = if (held) -1.0 else 0.0) }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
        }
    }
}

private const val HOLD_PAD_TAP_PULSE_MS = 180L

/** Press-and-hold pad: reports held state; plain tap and assistive activation also work (brief hold). */
@Composable
private fun HoldPad(
    label: String,
    contentDescription: String,
    tag: String,
    onHeld: (Boolean) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var held by remember { mutableStateOf(false) }
    var tapPulseJob by remember { mutableStateOf<Job?>(null) }
    val latestOnHeld by rememberUpdatedState(onHeld)

    ThemedHoldActionButton(
        active = held,
        onHoldStart = {
            tapPulseJob?.cancel()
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
            held = true
            latestOnHeld(true)
            tapPulseJob =
                scope.launch {
                    try {
                        delay(HOLD_PAD_TAP_PULSE_MS)
                    } finally {
                        held = false
                        latestOnHeld(false)
                    }
                }
        },
        contentDescription = contentDescription,
        stateDescription = if (held) "Held" else "Released",
        shape = MaterialTheme.shapes.medium,
        tonalElevation = 4.dp,
        pointerInputKey = tag,
        modifier = Modifier
            .defaultMinSize(minWidth = 64.dp, minHeight = 56.dp)
            .testTag(tag),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 8.dp),
        )
    }
}
