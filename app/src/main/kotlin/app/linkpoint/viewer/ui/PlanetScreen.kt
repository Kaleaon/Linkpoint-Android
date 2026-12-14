package app.linkpoint.viewer.ui

import android.view.SurfaceView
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
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.linkpoint.core.diagnostics.BugReportSeverity
import app.linkpoint.core.worlds.MoveInput
import app.linkpoint.core.worlds.WorldSession
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedHoldActionButton
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.world.FilamentRuntimeState
import app.linkpoint.viewer.world.PlanetRenderer
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference

private const val HOLD_PAD_TAP_PULSE_MS = 180L
private const val TURN_YAW_RATE_RAD_PER_SEC = 1.8
private const val LOOK_PITCH_RATE_RAD_PER_SEC = 1.2
private const val READOUT_POLL_MS = 250L

private data class PlanetReadoutSnapshot(
    val x: Double,
    val y: Double,
    val z: Double,
    val grounded: Boolean,
)

/**
 * B0 manifold planet screen. Controls are accessible press-and-hold / tap actions
 * arranged in a responsive two-tier dock that fits inside 360dp viewports at default
 * and 200% font scale. Movement intent is written into an [AtomicReference] the
 * renderer reads each frame; the session itself is f64 world space (see [WorldSession]).
 */
@Composable
fun PlanetScreen(
    host: ViewerHost,
    session: WorldSession,
    isInPip: Boolean = false,
) {
    val performHaptic = rememberHapticPerformer()
    val look = LocalLinkpointLook.current
    val inputRef = remember(session) { AtomicReference(MoveInput.NONE) }
    var fly by rememberSaveable { mutableStateOf(false) }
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
    var rendererErrorDetail by remember {
        mutableStateOf(
            FilamentRuntimeState.initError?.let { err ->
                err.message?.trim()?.takeIf { it.isNotEmpty() }?.take(120) ?: err::class.java.simpleName
            },
        )
    }

    fun update(transform: (MoveInput) -> MoveInput) {
        val _ = inputRef.updateAndGet(transform)
    }

    BackHandler {
        host.leaveWorld()
    }

    LaunchedEffect(session, fly) {
        update { it.copy(fly = fly, descend = if (fly) it.descend else false) }
    }

    DisposableEffect(session) {
        onDispose {
            inputRef.set(MoveInput.NONE)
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

    Box(Modifier.fillMaxSize()) {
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
                onRelease = { sv ->
                    val renderer = sv.tag as? PlanetRenderer
                    if (renderer != null) {
                        sv.holder.removeCallback(renderer)
                        renderer.destroy()
                        sv.tag = null
                    }
                },
                modifier = Modifier.fillMaxSize().testTag("planet_surface"),
            )
        }

        if (!isInPip) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .systemBarsPadding()
                    .padding(12.dp),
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
                            onClick = { host.leaveWorld() },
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
                                update { it.copy(pitchRate = if (held) LOOK_PITCH_RATE_RAD_PER_SEC else 0.0) }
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
                                update { it.copy(pitchRate = if (held) -LOOK_PITCH_RATE_RAD_PER_SEC else 0.0) }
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
                                update { it.copy(jump = held) }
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
                                update { it.copy(descend = held) }
                            }
                        }
                        val flyControl: @Composable (Modifier) -> Unit = { mod ->
                            ThemedButton(
                                onClick = {
                                    val nextFly = !fly
                                    performHaptic(if (nextFly) HapticEffect.TOGGLE_ON else HapticEffect.TOGGLE_OFF)
                                    fly = nextFly
                                    update { it.copy(fly = nextFly, descend = if (nextFly) it.descend else false) }
                                },
                                variant = if (fly) ThemedButtonVariant.TONAL else ThemedButtonVariant.OUTLINED,
                                contentPadding = upperPillPadding,
                                modifier = mod
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .semantics { stateDescription = flyStateDesc }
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
                                        update { it.copy(yawRate = if (held) TURN_YAW_RATE_RAD_PER_SEC else 0.0) }
                                    }
                                    PlanetHoldAction(
                                        label = "⟳",
                                        contentDescription = stringResource(R.string.planet_action_turn_right_cd),
                                        tag = "planet_turn_right",
                                        shape = look.panelShape,
                                        border = pillBorder,
                                        modifier = Modifier.defaultMinSize(minWidth = 56.dp, minHeight = 56.dp),
                                    ) { held ->
                                        update { it.copy(yawRate = if (held) -TURN_YAW_RATE_RAD_PER_SEC else 0.0) }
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
                                        update { it.copy(strafe = if (held) -1.0 else 0.0) }
                                    }
                                    PlanetHoldAction(
                                        label = "▶",
                                        contentDescription = stringResource(R.string.planet_action_strafe_right_cd),
                                        tag = "planet_strafe_right",
                                        shape = look.panelShape,
                                        border = pillBorder,
                                        modifier = Modifier.defaultMinSize(minWidth = 56.dp, minHeight = 56.dp),
                                    ) { held ->
                                        update { it.copy(strafe = if (held) 1.0 else 0.0) }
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
                                    update { it.copy(forward = if (held) 1.0 else 0.0) }
                                }
                                PlanetHoldAction(
                                    label = "▼",
                                    contentDescription = stringResource(R.string.planet_action_backward_cd),
                                    tag = "planet_back",
                                    shape = look.panelShape,
                                    border = pillBorder,
                                    modifier = Modifier.defaultMinSize(minWidth = 56.dp, minHeight = 56.dp),
                                ) { held ->
                                    update { it.copy(forward = if (held) -1.0 else 0.0) }
                                }
                            }
                        }
                    }
                }
            }
        }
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
