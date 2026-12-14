package app.linkpoint.viewer.ui

import android.view.SurfaceView
import androidx.activity.compose.BackHandler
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
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.linkpoint.core.diagnostics.BugReportSeverity
import app.linkpoint.core.worlds.MoveInput
import app.linkpoint.core.worlds.WorldSession
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedHoldActionButton
import app.linkpoint.viewer.world.FilamentRuntimeState
import app.linkpoint.viewer.world.PlanetMeshes
import app.linkpoint.viewer.world.PlanetRenderer
import app.linkpoint.viewer.world.RenderBackendProbe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference

/**
 * B0 manifold planet screen. Controls are plain hold/tap pads (no
 * long-press or gesture-only input — Joe's phone has neither to spare).
 * Movement intent is written into an [AtomicReference] the renderer reads
 * each frame; the session itself is f64 world space (see WorldSession).
 */
@Composable
fun PlanetScreen(host: ViewerHost, session: WorldSession) {
    val context = LocalContext.current
    val inputRef = remember(session) { AtomicReference(MoveInput.NONE) }
    var fly by remember(session) { mutableStateOf(false) }
    var readout by remember(session) { mutableStateOf("") }
    var retryNonce by remember(session) { mutableIntStateOf(0) }
    var meshes by remember(session) { mutableStateOf<PlanetMeshes?>(null) }
    var rendererError by remember(session) { mutableStateOf<String?>(null) }

    BackHandler {
        host.leaveWorld()
    }

    DisposableEffect(session) {
        onDispose {
            inputRef.set(MoveInput.NONE)
        }
    }

    fun update(transform: (MoveInput) -> MoveInput) {
        val _ = inputRef.updateAndGet(transform)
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

    LaunchedEffect(session, retryNonce) {
        val initError = FilamentRuntimeState.initError
        if (initError != null) {
            val detail = initError.message?.trim()?.takeIf { it.isNotEmpty() }?.take(120)
                ?: initError::class.java.simpleName
            rendererError = "Could not start the 3D planet renderer ($detail)."
            return@LaunchedEffect
        }
        val (glesMajor, glesMinor) = RenderBackendProbe.detectDeviceGlEsVersion(context)
        if (glesMajor in 1 until 3) {
            rendererError =
                "OpenGL ES $glesMajor.$glesMinor detected; OpenGL ES 3.0+ is required for 3D planet rendering."
            return@LaunchedEffect
        }
        if (meshes == null) {
            try {
                meshes = withContext(Dispatchers.Default) {
                    PlanetRenderer.generateMeshes(session)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                val _ = host.bugReporter.captureException(
                    throwable = t,
                    severity = BugReportSeverity.RENDERER_ERROR,
                    title = "PlanetMesh generation failed",
                )
                val detail = t.message?.trim()?.takeIf { it.isNotEmpty() }?.take(120)
                    ?: t::class.java.simpleName
                rendererError = "Could not generate planet terrain ($detail)."
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        val errorMessage = rendererError
        val readyMeshes = meshes
        if (errorMessage == null && readyMeshes != null) {
            key(session, retryNonce) {
                AndroidView(
                    factory = { ctx ->
                        SurfaceView(ctx).also { sv ->
                            try {
                                val renderer = PlanetRenderer(ctx, session, readyMeshes) { inputRef.get() }
                                sv.holder.addCallback(renderer)
                                sv.tag = renderer
                            } catch (t: Throwable) {
                                val _ = host.bugReporter.captureException(
                                    throwable = t,
                                    severity = BugReportSeverity.RENDERER_ERROR,
                                    title = "PlanetRenderer init failed",
                                )
                                val detail = t.message?.trim()?.takeIf { it.isNotEmpty() }?.take(120)
                                    ?: t::class.java.simpleName
                                rendererError = "Could not start the 3D planet renderer ($detail)."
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
                                update {
                                    if (f) {
                                        it.copy(fly = true)
                                    } else {
                                        it.copy(fly = false, jump = false, descend = false)
                                    }
                                }
                            },
                            variant = if (fly) ThemedButtonVariant.TONAL else ThemedButtonVariant.OUTLINED,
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

        if (errorMessage != null) {
            ElevatedCard(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 24.dp)
                    .testTag("planet_renderer_unavailable"),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = session.params.name,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ThemedButton(
                            onClick = {
                                rendererError = null
                                retryNonce += 1
                            },
                            variant = ThemedButtonVariant.PRIMARY,
                            modifier = Modifier.testTag("planet_retry"),
                        ) { Text("Retry") }
                        ThemedButton(
                            onClick = { host.leaveWorld() },
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier.testTag("planet_fallback_leave"),
                        ) { Text("Leave") }
                    }
                }
            }
        } else if (readyMeshes == null) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                tonalElevation = 2.dp,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 24.dp)
                    .testTag("planet_renderer_loading"),
            ) {
                LinkpointLoadingState(
                    layout = LinkpointLoadingLayout.Inline,
                    label = "Loading ${session.params.name}…",
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                )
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
