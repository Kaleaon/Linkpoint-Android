package app.linkpoint.viewer.ui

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.ViewerHost
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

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

    val mapGrid: @Composable (Modifier) -> Unit = { mod ->
        // Tiles come from Second Life's map server; other grids advertise none, so those show open water.
        LazyVerticalGrid(
            columns = GridCells.Fixed(5),
            modifier = mod.border(1.dp, cs.outlineVariant),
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
                        contentDescription = "Region ${t.x}, ${t.y}",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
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
