package app.linkpoint.viewer.ui

import android.view.SurfaceView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.linkpoint.core.diagnostics.BugReportSeverity
import app.linkpoint.core.worlds.MoveInput
import app.linkpoint.core.worlds.WorldSession
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedHoldActionButton
import app.linkpoint.viewer.world.FilamentRuntimeState
import app.linkpoint.viewer.world.PlanetRenderer
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference

/**
 * B0 manifold planet screen. Controls are plain hold/tap pads (no
 * long-press or gesture-only input — Joe's phone has neither to spare).
 * Movement intent is written into an [AtomicReference] the renderer reads
 * each frame; the session itself is f64 world space (see WorldSession).
 */
@Composable
fun PlanetScreen(host: ViewerHost, session: WorldSession) {
    val inputRef = remember { AtomicReference(MoveInput.NONE) }
    var fly by remember { mutableStateOf(false) }
    var worldState by remember(session) { mutableStateOf(session.state) }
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

    LaunchedEffect(session) {
        while (true) {
            worldState = session.state
            delay(250)
        }
    }

    val statusLabel = stringResource(
        if (worldState.grounded) {
            R.string.world_planet_status_grounded
        } else {
            R.string.world_planet_status_airborne
        },
    )
    val coordsReadout = stringResource(
        R.string.world_planet_coords_readout,
        worldState.position.x,
        worldState.position.y,
        worldState.position.z,
        statusLabel,
    )
    val headerSubtitle = stringResource(
        R.string.world_planet_header_subtitle,
        session.displayName,
        session.params.seed,
        coordsReadout,
    )
    val flyStateDescription = stringResource(
        if (fly) {
            R.string.world_planet_fly_state_on
        } else {
            R.string.world_planet_fly_state_off
        },
    )

    Box(Modifier.fillMaxSize()) {
        val initErrorDetail = rendererErrorDetail
        if (initErrorDetail != null) {
            ThemedCard(
                contentPadding = PaddingValues(16.dp),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 24.dp)
                    .testTag("planet_renderer_unavailable"),
            ) {
                Text(
                    text = stringResource(R.string.render_fallback_filament_init_failed, initErrorDetail),
                    style = MaterialTheme.typography.bodyMedium,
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
                        sv.tag = null
                        renderer.destroy()
                    }
                },
                modifier = Modifier.fillMaxSize().testTag("planet_surface"),
            )
        }

        Column(
            Modifier.fillMaxSize().systemBarsPadding().padding(12.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            ThemedCard(
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Public,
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
                            text = headerSubtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    ThemedButton(
                        onClick = { host.leaveWorld() },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier.testTag("planet_leave"),
                    ) {
                        Text(stringResource(R.string.world_planet_leave))
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    // Left cluster: turn + strafe
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HoldPad(
                            label = "⟲",
                            contentDescription = stringResource(R.string.world_planet_turn_left_cd),
                            tag = "planet_turn_left",
                        ) { held ->
                            update { it.copy(yawRate = if (held) TURN_YAW_RATE_RAD_PER_SEC else 0.0) }
                        }
                        HoldPad(
                            label = "⟳",
                            contentDescription = stringResource(R.string.world_planet_turn_right_cd),
                            tag = "planet_turn_right",
                        ) { held ->
                            update { it.copy(yawRate = if (held) -TURN_YAW_RATE_RAD_PER_SEC else 0.0) }
                        }
                    }
                    // Right cluster: look + jump/fly
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HoldPad(
                            label = stringResource(R.string.world_planet_look_up_label),
                            contentDescription = stringResource(R.string.world_planet_look_up_cd),
                            tag = "planet_look_up",
                        ) { held ->
                            update { it.copy(pitchRate = if (held) LOOK_PITCH_RATE_RAD_PER_SEC else 0.0) }
                        }
                        HoldPad(
                            label = stringResource(R.string.world_planet_look_down_label),
                            contentDescription = stringResource(R.string.world_planet_look_down_cd),
                            tag = "planet_look_down",
                        ) { held ->
                            update { it.copy(pitchRate = if (held) -LOOK_PITCH_RATE_RAD_PER_SEC else 0.0) }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HoldPad(
                            label = "◀",
                            contentDescription = stringResource(R.string.world_planet_strafe_left_cd),
                            tag = "planet_strafe_left",
                        ) { held ->
                            update { it.copy(strafe = if (held) -1.0 else 0.0) }
                        }
                        HoldPad(
                            label = "▶",
                            contentDescription = stringResource(R.string.world_planet_strafe_right_cd),
                            tag = "planet_strafe_right",
                        ) { held ->
                            update { it.copy(strafe = if (held) 1.0 else 0.0) }
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            val jumpLabel = stringResource(if (fly) R.string.world_world_up else R.string.world_world_jump)
                            HoldPad(
                                label = jumpLabel,
                                contentDescription = jumpLabel,
                                tag = "planet_jump",
                                emphasized = true,
                            ) { held ->
                                update { it.copy(jump = held) }
                            }
                            if (fly) {
                                val descendLabel = stringResource(R.string.world_world_down)
                                HoldPad(
                                    label = descendLabel,
                                    contentDescription = descendLabel,
                                    tag = "planet_descend",
                                ) { held ->
                                    update { it.copy(descend = held) }
                                }
                            }
                        }
                        ThemedButton(
                            onClick = {
                                fly = !fly
                                val f = fly
                                update { it.copy(fly = f, descend = if (f) it.descend else false) }
                            },
                            variant = ThemedButtonVariant.OUTLINED,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier
                                .defaultMinSize(minWidth = 64.dp, minHeight = 56.dp)
                                .semantics { stateDescription = flyStateDescription }
                                .testTag("planet_fly"),
                        ) {
                            Text(
                                text = stringResource(
                                    if (fly) R.string.world_planet_fly_active else R.string.world_world_fly,
                                ),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        HoldPad(
                            label = "▲",
                            contentDescription = stringResource(R.string.world_planet_move_forward_cd),
                            tag = "planet_forward",
                        ) { held ->
                            update { it.copy(forward = if (held) 1.0 else 0.0) }
                        }
                        HoldPad(
                            label = "▼",
                            contentDescription = stringResource(R.string.world_planet_move_backward_cd),
                            tag = "planet_back",
                        ) { held ->
                            update { it.copy(forward = if (held) -1.0 else 0.0) }
                        }
                    }
                }
                Spacer(Modifier.size(4.dp))
            }
        }
    }
}

private const val HOLD_PAD_TAP_PULSE_MS = 180L
private const val TURN_YAW_RATE_RAD_PER_SEC = 1.8
private const val LOOK_PITCH_RATE_RAD_PER_SEC = 1.2

/** Press-and-hold pad: reports held state; plain tap and assistive activation also work (brief hold). */
@Composable
private fun HoldPad(
    label: String,
    contentDescription: String,
    tag: String,
    emphasized: Boolean = false,
    onHeld: (Boolean) -> Unit,
) {
    val look = LocalLinkpointLook.current
    val scope = rememberCoroutineScope()
    var held by remember { mutableStateOf(false) }
    var tapPulseJob by remember { mutableStateOf<Job?>(null) }
    val latestOnHeld by rememberUpdatedState(onHeld)
    val stateDescription = stringResource(
        if (held) R.string.world_planet_pad_state_held else R.string.world_planet_pad_state_released,
    )
    val usePrimaryColors = emphasized || held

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
        stateDescription = stateDescription,
        shape = look.buttonShape,
        containerColor = if (usePrimaryColors) look.primaryButtonContainer else look.tonalButtonContainer,
        contentColor = if (usePrimaryColors) look.primaryButtonContent else look.tonalButtonContent,
        border = if (emphasized) null else BorderStroke(look.controlBorderWidth, look.outlinedButtonBorder),
        tonalElevation = look.cardElevation,
        pointerInputKey = tag,
        modifier = Modifier
            .defaultMinSize(minWidth = 56.dp, minHeight = 56.dp)
            .testTag(tag),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
    }
}
