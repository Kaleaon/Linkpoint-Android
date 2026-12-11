package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedToolPanel

/**
 * In-world Gestures quick-play sheet for the 3D view, opened from the HUD cockpit's
 * Gestures chip (`world_gestures_chip` in WorldScreen).
 *
 * Theme-matched to every style: the sheet is a [ThemedToolPanel] and its rows draw only
 * from [MaterialTheme] / the active palette, so it restyles with all 8 NavChrome layout
 * styles (LCARS split-frame pills, Metro top-pivot tiles, Terminal wireframe, Orbital HUD,
 * dock / rail / editorial / compact) and every colour palette — no hardcoded colours here.
 *
 * Behaviour mirrors the full Gestures Manager ([GesturesScreen]): active gestures play in
 * one tap, inventory gesture assets (`assetType == 21`) can be played directly or
 * activated/deactivated, and the Gestures system folder is fetched on open.
 */
@Composable
fun WorldGesturesSheet(
    host: ViewerHost,
    modifier: Modifier = Modifier,
    onClose: (() -> Unit)? = null,
) {
    val activeGestures by host.session.activeGestures.collectAsState()
    val inv by host.session.inventory.collectAsState()
    val activeIds = remember(activeGestures) { activeGestures.map { it.itemId }.toSet() }

    // Fetch the Gestures system folder (typeDefault == 21) automatically when opened.
    LaunchedEffect(inv.folders.size) {
        val gestureFolder = inv.folders.values.firstOrNull { it.typeDefault == 21 }?.id
        if (gestureFolder != null && gestureFolder !in inv.loaded) {
            try {
                host.session.fetchInventoryFolder(gestureFolder)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // Best-effort folder load; active gestures remain usable.
            }
        }
    }

    val inventoryGestures: List<InventoryItem> = remember(inv.items) {
        inv.items.values.flatten()
            .filter { it.assetType == 21 }
            .distinctBy { it.id }
            .sortedBy { it.name.lowercase() }
    }

    ThemedToolPanel(
        title = "Gestures",
        subtitle = "${activeGestures.size} active · tap play to use a gesture in-world",
        accentColor = MaterialTheme.colorScheme.secondary,
        onClose = onClose,
        modifier = modifier.testTag("world_gestures_sheet"),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "sec_active") {
                ThemedSectionTitle("Active Gestures (${activeGestures.size})")
            }
            if (activeGestures.isEmpty()) {
                item(key = "empty_active") {
                    Text(
                        "No active gestures yet. Activate one from your inventory below.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                items(activeGestures, key = { "world_active_${it.itemId}" }) { g ->
                    val gestureName = g.name.ifBlank { g.trigger.ifBlank { "Gesture ${g.itemId.toString().take(8)}" } }
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.5f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = gestureName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val triggerInfo = buildString {
                                    if (g.trigger.isNotBlank()) append("Trigger: ${g.trigger}")
                                    if (g.replaceWith.isNotBlank()) {
                                        if (isNotEmpty()) append(" → ")
                                        append(g.replaceWith)
                                    }
                                    if (isNotEmpty()) append(" · ")
                                    append(if (g.loaded) "${g.steps.size} steps" else "loading asset…")
                                }
                                Text(
                                    text = triggerInfo,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            FilledTonalIconButton(
                                onClick = { host.session.playGesture(g) },
                                modifier = Modifier.testTag("world_gesture_play_${g.itemId}").minimumInteractiveComponentSize(),
                            ) {
                                Icon(Icons.Filled.PlayArrow, contentDescription = "Play $gestureName")
                            }
                            IconButton(
                                onClick = { host.session.deactivateGesture(g.itemId) },
                                modifier = Modifier.testTag("world_gesture_deactivate_${g.itemId}").minimumInteractiveComponentSize(),
                            ) {
                                Icon(Icons.Filled.Close, contentDescription = "Deactivate $gestureName")
                            }
                        }
                    }
                }
            }

            item(key = "sec_inv") {
                Spacer(Modifier.height(4.dp))
                ThemedSectionTitle("Inventory Gestures (${inventoryGestures.size})")
            }
            if (inventoryGestures.isEmpty()) {
                item(key = "empty_inv") {
                    Text(
                        "Open your Gestures folder in Inventory if your gestures have not loaded yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                items(inventoryGestures, key = { "world_inv_${it.id}" }) { item ->
                    val isActive = item.id in activeIds
                    val itemName = item.name.ifBlank { "Gesture ${item.id.toString().take(8)}" }
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.45f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(itemName, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    if (isActive) "Active" else item.description.ifBlank { "Inactive gesture" },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(
                                onClick = { host.session.playGestureItem(item) },
                                modifier = Modifier.testTag("world_gesture_item_play_${item.id}").minimumInteractiveComponentSize(),
                            ) {
                                Icon(Icons.Filled.PlayArrow, contentDescription = "Play $itemName")
                            }
                            IconButton(
                                onClick = {
                                    if (isActive) host.session.deactivateGesture(item.id)
                                    else host.session.activateGesture(item)
                                },
                                modifier = Modifier.testTag("world_gesture_item_toggle_${item.id}").minimumInteractiveComponentSize(),
                            ) {
                                Icon(
                                    Icons.Filled.PowerSettingsNew,
                                    contentDescription = if (isActive) "Deactivate $itemName" else "Activate $itemName",
                                    tint = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
