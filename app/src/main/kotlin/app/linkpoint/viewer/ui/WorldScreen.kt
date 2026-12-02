package app.linkpoint.viewer.ui

import android.view.SurfaceView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.world.WorldRenderer
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
fun WorldScreen(
    host: ViewerHost,
    zenMode: Boolean = false,
    onToggleZen: () -> Unit = {},
) {
    val ctx = LocalContext.current.applicationContext
    val renderer = remember { WorldRenderer(ctx, host.session, host.meshes, host.textures, host.sculpts, host.materials) }
    val skyIbl by host.dynamicSkyIbl.collectAsState()
    LaunchedEffect(skyIbl) { renderer.dynamicSkyIbl = skyIbl }
    val shadowDetail by host.shadowDetail.collectAsState()
    LaunchedEffect(shadowDetail) { renderer.shadowDetail = shadowDetail }
    val glowOn by host.glowOn.collectAsState()
    LaunchedEffect(glowOn) { renderer.glowOn = glowOn }
    val owner = LocalLifecycleOwner.current

    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) renderer.start()
            if (e == Lifecycle.Event.ON_PAUSE) renderer.stop()
        }
        owner.lifecycle.addObserver(obs)
        if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) renderer.start()
        onDispose {
            owner.lifecycle.removeObserver(obs)
            host.session.setMovement(0, 0)
            renderer.destroy()
        }
    }

    var pad by remember { mutableStateOf(Offset.Zero) } // -1..1, x right, y down
    var fly by remember { mutableStateOf(false) }
    var up by remember { mutableIntStateOf(0) }
    var stats by remember { mutableStateOf(renderer.stats) }
    var wornHuds by remember { mutableStateOf(renderer.wornHuds) }
    var displayedHud by remember { mutableStateOf(renderer.displayedHudId) }
    var hudMenuOpen by remember { mutableStateOf(false) }

    // Send movement at 10 Hz while any control is active, using the camera heading as the avatar's heading.
    LaunchedEffect(Unit) {
        while (true) {
            val fwd = if (pad.y < -0.3f) 1 else if (pad.y > 0.3f) -1 else 0
            val strafe = if (pad.x < -0.3f) 1 else if (pad.x > 0.3f) -1 else 0
            host.session.setMovement(fwd, strafe, up, renderer.yaw, fly)
            stats = renderer.stats
            wornHuds = renderer.wornHuds
            displayedHud = renderer.displayedHudId
            delay(100)
        }
    }

    val cs = MaterialTheme.colorScheme
    val layout = LocalLinkpointLayout.current
    val hudInsetModifier = if (zenMode) Modifier.systemBarsPadding() else Modifier

    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { c -> SurfaceView(c).also { renderer.attach(it) } }, modifier = Modifier.fillMaxSize())

        Box(Modifier.fillMaxSize().then(hudInsetModifier)) {
            if (!zenMode) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp),
                    shape = MaterialTheme.shapes.small,
                    color = cs.surface.copy(alpha = 0.78f),
                    contentColor = cs.onSurface,
                    border = if (layout.borderWidth > 0.dp) BorderStroke(layout.borderWidth, cs.outlineVariant.copy(alpha = 0.75f)) else null,
                ) {
                    Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                        Text("${stats.drawn} drawn / ${stats.objectsInRegion} objects · ${stats.fps} fps", style = MaterialTheme.typography.labelSmall)
                        Text("${stats.avatars} avatars (placeholders) · ${stats.particles} particles", style = MaterialTheme.typography.labelSmall)
                        if (stats.meshesPending > 0 || stats.meshesFailed > 0) {
                            Text("meshes: ${stats.meshesPending} loading, ${stats.meshesFailed} failed", style = MaterialTheme.typography.labelSmall)
                        }
                        if (stats.sculptsSkipped > 0) {
                            Text("${stats.sculptsSkipped} sculpts failed to load", style = MaterialTheme.typography.labelSmall)
                        }
                        if (stats.texturesPending > 0) {
                            Text("${stats.texturesPending} textures loading", style = MaterialTheme.typography.labelSmall)
                        }
                        if (!stats.dynamicSkyIbl) {
                            Text("Dynamic sky lighting off — flat sky", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }

            // 1-tap Zen 3D toggle (design §7)
            FilledTonalIconButton(
                onClick = onToggleZen,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = cs.surface.copy(alpha = 0.78f),
                    contentColor = cs.onSurface,
                ),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("world_zen_toggle"),
            ) {
                Icon(
                    imageVector = if (zenMode) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
                    contentDescription = if (zenMode) "Exit Zen 3D mode" else "Enter Zen 3D mode",
                )
            }

            // Virtual move pad.
            val padSize = 120.dp
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(20.dp)
                    .size(padSize)
                    .clip(CircleShape)
                    .background(cs.surface.copy(alpha = 0.55f))
                    .border(1.5.dp, cs.outlineVariant.copy(alpha = 0.7f), CircleShape)
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { pad = Offset.Zero },
                            onDragEnd = { pad = Offset.Zero },
                            onDragCancel = { pad = Offset.Zero },
                        ) { change, _ ->
                            val r = size.width / 2f
                            val p = (change.position - Offset(r, r))
                            pad = Offset((p.x / r).coerceIn(-1f, 1f), (p.y / r).coerceIn(-1f, 1f))
                        }
                    },
            ) {
                val r = with(LocalDensity.current) { padSize.toPx() } / 2f
                Box(
                    Modifier
                        .align(Alignment.Center)
                        .offset { IntOffset((pad.x * r * 0.6f).roundToInt(), (pad.y * r * 0.6f).roundToInt()) }
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(cs.primary),
                )
            }

            Column(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(20.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (fly) {
                    FilledTonalButton(
                        onClick = {},
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.pointerInput(Unit) {
                            detectDragGestures(onDragStart = { up = 1 }, onDragEnd = { up = 0 }, onDragCancel = { up = 0 }) { _, _ -> }
                        },
                    ) { Text("Up") }
                    FilledTonalButton(
                        onClick = {},
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.pointerInput(Unit) {
                            detectDragGestures(onDragStart = { up = -1 }, onDragEnd = { up = 0 }, onDragCancel = { up = 0 }) { _, _ -> }
                        },
                    ) { Text("Down") }
                }
                FilterChip(
                    selected = fly,
                    onClick = { fly = !fly; if (!fly) up = 0 },
                    shape = MaterialTheme.shapes.small,
                    label = { Text("Fly") },
                )
                // Lumiya's HUD button: shown only while HUDs are worn (its
                // hasHUDs gate). One worn HUD toggles directly; several open
                // the picker Lumiya shows as a dialog.
                if (wornHuds.isNotEmpty()) {
                    Box {
                        FilterChip(
                            selected = displayedHud != null,
                            onClick = {
                                if (wornHuds.size == 1) {
                                    val only = wornHuds[0].localId
                                    renderer.selectHud(if (displayedHud == only) null else only)
                                    displayedHud = renderer.displayedHudId
                                } else {
                                    hudMenuOpen = true
                                }
                            },
                            shape = MaterialTheme.shapes.small,
                            label = { Text("HUD") },
                            modifier = Modifier.testTag("world_hud_button"),
                        )
                        DropdownMenu(expanded = hudMenuOpen, onDismissRequest = { hudMenuOpen = false }) {
                            for (option in wornHuds) {
                                DropdownMenuItem(
                                    text = { Text(if (displayedHud == option.localId) "${option.label} · shown" else option.label) },
                                    onClick = {
                                        renderer.selectHud(option.localId)
                                        displayedHud = renderer.displayedHudId
                                        hudMenuOpen = false
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("None") },
                                onClick = {
                                    renderer.selectHud(null)
                                    displayedHud = null
                                    hudMenuOpen = false
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
