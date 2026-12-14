package app.linkpoint.viewer.ui

import android.view.SurfaceView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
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
import app.linkpoint.viewer.world.PlanetRenderSettings
import app.linkpoint.viewer.world.PlanetRenderSurface
import app.linkpoint.viewer.world.RenderBackendProbe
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
    var readout by remember { mutableStateOf("") }
    var rendererErrorDetail by remember { mutableStateOf<String?>(null) }
    var activeRenderer by remember { mutableStateOf<PlanetRenderSurface?>(null) }

    val drawDistanceMeters by host.drawDistanceMeters.collectAsState()
    val maxDrawnObjects by host.maxDrawnObjects.collectAsState()
    val lodFactor by host.lodFactor.collectAsState()
    val dynamicResolutionEnabled by host.dynamicResolutionEnabled.collectAsState()
    val antiAliasingMode by host.antiAliasingMode.collectAsState()
    val batterySaverEnabled by host.batterySaverEnabled.collectAsState()
    val vsyncMode by host.vsyncMode.collectAsState()
    val renderEngineBackend by host.renderEngineBackend.collectAsState()
    val filamentGraphicsApi by host.filamentGraphicsApi.collectAsState()

    val renderSettings = remember(
        drawDistanceMeters,
        maxDrawnObjects,
        lodFactor,
        dynamicResolutionEnabled,
        antiAliasingMode,
        batterySaverEnabled,
        vsyncMode,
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
            renderEngineBackend = renderEngineBackend,
            filamentGraphicsApi = filamentGraphicsApi,
        )
    }

    LaunchedEffect(activeRenderer, renderSettings) {
        activeRenderer?.updateSettings(renderSettings)
    }

    LaunchedEffect(renderEngineBackend, filamentGraphicsApi) {
        rendererErrorDetail = null
    }

    fun update(transform: (MoveInput) -> MoveInput) {
        inputRef.updateAndGet(transform)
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

    Box(Modifier.fillMaxSize()) {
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
            key(renderEngineBackend, filamentGraphicsApi) {
                AndroidView(
                    factory = { ctx ->
                        SurfaceView(ctx).also { sv ->
                            try {
                                val (renderer, _) = RenderBackendProbe.createPlanetRendererWithFallback(
                                    context = ctx,
                                    session = session,
                                    settings = renderSettings,
                                ) { inputRef.get() }
                                sv.holder.addCallback(renderer)
                                sv.tag = renderer
                                activeRenderer = renderer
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
                        val renderer = sv.tag as? PlanetRenderSurface
                        if (renderer != null) {
                            if (activeRenderer === renderer) {
                                activeRenderer = null
                            }
                            sv.holder.removeCallback(renderer)
                            sv.tag = null
                            renderer.destroy()
                        }
                    },
                    modifier = Modifier.fillMaxSize().testTag("planet_surface"),
                )
            }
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
                        HoldPad("⟲", "Turn left", "planet_turn_left") { held ->
                            update { it.copy(yawRate = if (held) TURN_YAW_RATE_RAD_PER_SEC else 0.0) }
                        }
                        HoldPad("⟳", "Turn right", "planet_turn_right") { held ->
                            update { it.copy(yawRate = if (held) -TURN_YAW_RATE_RAD_PER_SEC else 0.0) }
                        }
                    }
                    // Right cluster: look + jump/fly
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HoldPad("Look ↑", "Look up", "planet_look_up") { held ->
                            update { it.copy(pitchRate = if (held) LOOK_PITCH_RATE_RAD_PER_SEC else 0.0) }
                        }
                        HoldPad("Look ↓", "Look down", "planet_look_down") { held ->
                            update { it.copy(pitchRate = if (held) -LOOK_PITCH_RATE_RAD_PER_SEC else 0.0) }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HoldPad("◀", "Strafe left", "planet_strafe_left") { held ->
                            update { it.copy(strafe = if (held) -1.0 else 0.0) }
                        }
                        HoldPad("▶", "Strafe right", "planet_strafe_right") { held ->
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
                            onClick = {
                                fly = !fly
                                val f = fly
                                update { it.copy(fly = f, descend = if (f) it.descend else false) }
                            },
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier.size(width = 76.dp, height = 56.dp).testTag("planet_fly"),
                        ) { Text(if (fly) "Fly ✓" else "Fly") }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        HoldPad("▲", "Move forward", "planet_forward") { held ->
                            update { it.copy(forward = if (held) 1.0 else 0.0) }
                        }
                        HoldPad("▼", "Move backward", "planet_back") { held ->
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
        modifier = Modifier.size(width = 64.dp, height = 56.dp).testTag(tag),
    ) {
        Text(label, style = MaterialTheme.typography.titleMedium)
    }
}
