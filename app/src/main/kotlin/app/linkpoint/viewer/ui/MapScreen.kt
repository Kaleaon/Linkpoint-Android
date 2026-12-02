package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.ViewerHost
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

internal object MapScreenAccessibility {
    const val CENTER_BADGE_LABEL = "YOU"

    fun formatMapGridDescription(regionName: String?, gridX: Int, gridY: Int): String {
        val label = regionName?.trim()?.takeIf { it.isNotEmpty() } ?: "$gridX, $gridY"
        return "5 by 5 region map centered on current region $label"
    }

    fun buildMapGridSemantics(description: String): SemanticsPropertyReceiver.() -> Unit = {
        role = Role.Image
        contentDescription = description
    }
}

internal fun Modifier.mapGridSummarySemantics(description: String): Modifier =
    this.clearAndSetSemantics(MapScreenAccessibility.buildMapGridSemantics(description))

@Composable
fun MapScreen(host: ViewerHost) {
    val region by host.session.region.collectAsState()
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    var destination by rememberSaveable { mutableStateOf("") }
    val r = region
    if (r == null || r.handle == 0L) {
        Empty("Waiting for region data.")
        return
    }
    val tiles = remember(r.gridX, r.gridY) { MapTiles.around(r.gridX, r.gridY, 2) }
    val cs = MaterialTheme.colorScheme
    val mapGridDescription = remember(r.name, r.gridX, r.gridY) {
        MapScreenAccessibility.formatMapGridDescription(r.name, r.gridX, r.gridY)
    }

    val mapGrid: @Composable (Modifier) -> Unit = { mod ->
        // Tiles come from Second Life's map server; other grids advertise none, so those show open water.
        LazyVerticalGrid(
            columns = GridCells.Fixed(5),
            modifier = mod
                .border(1.dp, cs.outlineVariant)
                .mapGridSummarySemantics(mapGridDescription),
            userScrollEnabled = false,
        ) {
            items(tiles, key = { "${it.x},${it.y}" }) { t ->
                Box(
                    Modifier
                        .aspectRatio(1f)
                        .background(Color(MapTiles.WATER_COLOR))
                        .then(if (t.center) Modifier.border(2.dp, cs.primary) else Modifier),
                ) {
                    AsyncImage(
                        MapTiles.tileUrl(t.x, t.y),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (t.center) {
                        val reticleHalo = cs.surface
                        val reticleInk = cs.onSurface
                        Canvas(
                            Modifier
                                .fillMaxSize()
                                .testTag("map_center_reticle"),
                        ) {
                            val cx = size.width / 2f
                            val cy = size.height / 2f
                            val ringRadius = (minOf(size.width, size.height) * 0.22f).coerceAtLeast(4f)
                            val tickOuter = (ringRadius * 1.55f).coerceAtMost(minOf(size.width, size.height) * 0.44f)
                            val tickInner = ringRadius * 0.65f

                            drawCircle(reticleHalo, radius = ringRadius, center = Offset(cx, cy), style = Stroke(width = 3.5f))
                            drawCircle(reticleInk, radius = ringRadius, center = Offset(cx, cy), style = Stroke(width = 1.75f))

                            val ticks = listOf(
                                Offset(cx - tickOuter, cy) to Offset(cx - tickInner, cy),
                                Offset(cx + tickInner, cy) to Offset(cx + tickOuter, cy),
                                Offset(cx, cy - tickOuter) to Offset(cx, cy - tickInner),
                                Offset(cx, cy + tickInner) to Offset(cx, cy + tickOuter),
                            )
                            for ((start, end) in ticks) {
                                drawLine(reticleHalo, start, end, strokeWidth = 3.5f, cap = StrokeCap.Round)
                                drawLine(reticleInk, start, end, strokeWidth = 1.75f, cap = StrokeCap.Round)
                            }
                        }
                        Surface(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(2.dp)
                                .testTag("map_center_badge"),
                            shape = MaterialTheme.shapes.extraSmall,
                            color = cs.primaryContainer,
                            contentColor = cs.onPrimaryContainer,
                            border = BorderStroke(1.dp, cs.onPrimaryContainer),
                        ) {
                            Text(
                                text = MapScreenAccessibility.CENTER_BADGE_LABEL,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
    }

    val parsedDestination = remember(destination) { SlurlParser.parse(destination) }
    val triggerTeleport: () -> Unit = {
        scope.launch {
            val dest = SlurlParser.parse(destination)
            if (dest == null) {
                snack.showSnackbar("Enter a valid region name, Region/x/y/z, or SLurl")
                return@launch
            }
            try {
                host.session.teleport(
                    dest.region,
                    dest.x.toFloat(),
                    dest.y.toFloat(),
                    dest.z.toFloat(),
                )
            } catch (e: Exception) {
                if (host.session.teleportSession.value == null) {
                    snack.showSnackbar(e.message ?: "Teleport failed")
                }
            }
        }
    }

    val controls: @Composable (Modifier) -> Unit = { mod ->
        Column(mod, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "${r.name ?: "—"} · ${MapTiles.ratingName(r.access)} · region ${r.gridX}, ${r.gridY}",
                style = MaterialTheme.typography.titleSmall,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = destination,
                    onValueChange = { destination = it },
                    modifier = Modifier.weight(1f).testTag("map_destination_input"),
                    label = { Text("Teleport to region or SLurl") },
                    placeholder = { Text("Region/128/128/30 or secondlife://…") },
                    isError = destination.isNotBlank() && parsedDestination == null,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { if (destination.isNotBlank()) triggerTeleport() }),
                    singleLine = true,
                )
                Button(
                    enabled = destination.isNotBlank(),
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("map_teleport_button"),
                    onClick = triggerTeleport,
                ) { Text("Go") }
            }
            if (destination.isNotBlank()) {
                Text(
                    text = parsedDestination?.let { "Destination: ${it.toDisplayLabel()}" }
                        ?: "Enter a valid region name, Region/x/y/z, or SLurl",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (parsedDestination != null) cs.onSurfaceVariant else cs.error,
                )
            }
            OutlinedButton(
                onClick = { host.session.teleportHome() },
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) { Text("Teleport home") }
            SnackbarHost(snack)
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().padding(12.dp)) {
        val availW = maxWidth
        val availH = maxHeight
        if (availW >= 600.dp) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                val gridSize = minOf(availH, availW * 0.48f)
                mapGrid(Modifier.size(gridSize).align(Alignment.CenterVertically))
                controls(Modifier.weight(1f).verticalScroll(rememberScrollState()))
            }
        } else {
            val gridSize = minOf(availW, availH * 0.56f)
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                mapGrid(Modifier.size(gridSize))
                controls(Modifier.fillMaxWidth())
            }
        }
    }
}
