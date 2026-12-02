package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.input.ActionCategory
import app.linkpoint.viewer.input.CapturedInput
import app.linkpoint.viewer.input.InputConfig
import app.linkpoint.viewer.input.KeyChord
import app.linkpoint.viewer.input.WorldAction
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import kotlin.math.roundToInt

private sealed class CaptureTarget {
    data class KeyboardSlot(val action: WorldAction, val slot: Int) : CaptureTarget()
    data class GamepadSlot(val action: WorldAction) : CaptureTarget()
}

private data class PendingConflict(
    val target: CaptureTarget,
    val captured: CapturedInput,
    val conflictingAction: WorldAction,
)

/**
 * Full-featured **Controls & Keybindings** screen for hardware keyboards (defaulting to standard
 * Second Life viewer controls) and Bluetooth/USB game controllers. Adapts to all 6 Linkpoint
 * layout packs via [ThemedToolPanel] and [ThemedSectionTitle].
 */
@Composable
fun ControlsSettingsScreen(host: ViewerHost) {
    val config by host.worldInput.config.collectAsState()
    val gamepads by host.worldInput.connectedGamepads.collectAsState()
    var captureTarget by remember { mutableStateOf<CaptureTarget?>(null) }
    var conflict by remember { mutableStateOf<PendingConflict?>(null) }

    // Wire live hardware capture whenever a rebind dialog is open.
    DisposableEffect(captureTarget) {
        val target = captureTarget
        if (target != null) {
            host.worldInput.captureListener = { captured ->
                when (target) {
                    is CaptureTarget.KeyboardSlot -> {
                        if (captured is CapturedInput.Keyboard) {
                            val existing = config.findKeyConflict(target.action, captured.chord)
                            if (existing != null) {
                                conflict = PendingConflict(target, captured, existing)
                            } else {
                                host.updateInputConfig(config.withKeyBinding(target.action, captured.chord, target.slot))
                            }
                            captureTarget = null
                        }
                    }
                    is CaptureTarget.GamepadSlot -> {
                        if (captured is CapturedInput.Gamepad) {
                            val existing = config.findGamepadConflict(target.action, captured.buttonCode)
                            if (existing != null) {
                                conflict = PendingConflict(target, captured, existing)
                            } else {
                                host.updateInputConfig(config.withGamepadBinding(target.action, captured.buttonCode))
                            }
                            captureTarget = null
                        }
                    }
                }
            }
        } else {
            host.worldInput.captureListener = null
        }
        onDispose {
            host.worldInput.captureListener = null
        }
    }

    val cs = MaterialTheme.colorScheme

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "controls_device_status") {
                ThemedToolPanel(
                    title = "Hardware Input",
                    subtitle = if (gamepads.isEmpty()) "Keyboard ready · No game controller detected"
                    else "Connected: ${gamepads.joinToString(", ")}",
                    headerActions = {
                        IconButton(
                            onClick = { host.worldInput.refreshConnectedGamepads() },
                            modifier = Modifier.testTag("controls_refresh_gamepads"),
                        ) {
                            Icon(Icons.Filled.Refresh, contentDescription = "Scan for controllers")
                        }
                    },
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Filled.Keyboard, contentDescription = null, tint = cs.primary)
                            Column {
                                Text("Hardware Keyboard (SL Standard)", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "WASD / Arrows move, Shift+A/D strafe, E/C jump/crouch, F fly, M mouselook",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant,
                                )
                            }
                        }
                        Switch(
                            checked = config.keyboardEnabled,
                            onCheckedChange = { host.updateInputConfig(config.copy(keyboardEnabled = it)) },
                            modifier = Modifier.testTag("controls_keyboard_toggle"),
                        )
                    }

                    HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Filled.Gamepad, contentDescription = null, tint = cs.secondary)
                            Column {
                                Text("Game Controller (Twin-Stick)", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "Left stick moves, Right stick orbits/looks, LT/RT zoom",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant,
                                )
                            }
                        }
                        Switch(
                            checked = config.gamepadEnabled,
                            onCheckedChange = { host.updateInputConfig(config.copy(gamepadEnabled = it)) },
                            modifier = Modifier.testTag("controls_gamepad_toggle"),
                        )
                    }
                }
            }

            item(key = "controls_tuning") {
                ThemedToolPanel(title = "Sensitivity & Axes") {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "Stick Deadzone: ${(config.stickDeadzone * 100f).roundToInt()}%",
                            style = MaterialTheme.typography.labelMedium,
                        )
                        Slider(
                            value = config.stickDeadzone,
                            onValueChange = { host.updateInputConfig(config.copy(stickDeadzone = it)) },
                            valueRange = 0.04f..0.40f,
                            modifier = Modifier.testTag("controls_deadzone_slider"),
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "Camera Look Sensitivity: ${"%.2f".format(config.lookSensitivity)}×",
                            style = MaterialTheme.typography.labelMedium,
                        )
                        Slider(
                            value = config.lookSensitivity,
                            onValueChange = { host.updateInputConfig(config.copy(lookSensitivity = it)) },
                            valueRange = 0.25f..2.5f,
                            modifier = Modifier.testTag("controls_sensitivity_slider"),
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "Keyboard Turn Speed: ${"%.1f".format(config.turnSpeedRadPerSec)} rad/s",
                            style = MaterialTheme.typography.labelMedium,
                        )
                        Slider(
                            value = config.turnSpeedRadPerSec,
                            onValueChange = { host.updateInputConfig(config.copy(turnSpeedRadPerSec = it)) },
                            valueRange = 0.8f..4.0f,
                            modifier = Modifier.testTag("controls_turn_speed_slider"),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Invert Look Y (Pitch)", style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = config.invertLookY,
                            onCheckedChange = { host.updateInputConfig(config.copy(invertLookY = it)) },
                            modifier = Modifier.testTag("controls_invert_y_toggle"),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Invert Look X (Yaw)", style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = config.invertLookX,
                            onCheckedChange = { host.updateInputConfig(config.copy(invertLookX = it)) },
                            modifier = Modifier.testTag("controls_invert_x_toggle"),
                        )
                    }
                }
            }

            item(key = "controls_reset_bar") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Tap any key or controller button chip to rebind",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                    OutlinedButton(
                        onClick = { host.updateInputConfig(InputConfig.DEFAULT) },
                        modifier = Modifier.testTag("controls_reset_defaults_button"),
                    ) {
                        Icon(Icons.Filled.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Reset SL Defaults")
                    }
                }
            }

            for (cat in ActionCategory.entries) {
                item(key = "cat_${cat.name}") {
                    ThemedSectionTitle(cat.label, modifier = Modifier.padding(top = 6.dp))
                }
                val actionsInCat = WorldAction.entries.filter { it.category == cat }
                items(actionsInCat, key = { it.name }) { action ->
                    val chords = config.keyBindings[action].orEmpty()
                    val gpCode = config.gamepadBindings[action] ?: 0
                    BindingRow(
                        action = action,
                        primaryKey = chords.getOrNull(0),
                        secondaryKey = chords.getOrNull(1),
                        gamepadCode = gpCode,
                        onEditPrimary = { captureTarget = CaptureTarget.KeyboardSlot(action, 0) },
                        onEditSecondary = { captureTarget = CaptureTarget.KeyboardSlot(action, 1) },
                        onEditGamepad = { captureTarget = CaptureTarget.GamepadSlot(action) },
                    )
                }
            }

            item(key = "controls_bottom_spacer") { Spacer(Modifier.height(24.dp)) }
        }
    }

    // Live hardware key/button capture modal
    val activeCapture = captureTarget
    if (activeCapture != null) {
        val actionLabel = when (activeCapture) {
            is CaptureTarget.KeyboardSlot -> "${activeCapture.action.label} (${if (activeCapture.slot == 0) "Primary" else "Alt"} Key)"
            is CaptureTarget.GamepadSlot -> "${activeCapture.action.label} (Controller Button)"
        }
        val prompt = when (activeCapture) {
            is CaptureTarget.KeyboardSlot -> "Press any hardware key or modifier chord (Ctrl / Alt / Shift + Key)…"
            is CaptureTarget.GamepadSlot -> "Press any button on your connected Bluetooth or USB controller…"
        }
        AlertDialog(
            onDismissRequest = { captureTarget = null },
            title = { Text("Rebind $actionLabel") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(prompt, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Listening for hardware input…",
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.primary,
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        when (activeCapture) {
                            is CaptureTarget.KeyboardSlot -> host.updateInputConfig(
                                config.withKeyBinding(activeCapture.action, null, activeCapture.slot),
                            )
                            is CaptureTarget.GamepadSlot -> host.updateInputConfig(
                                config.withGamepadBinding(activeCapture.action, 0),
                            )
                        }
                        captureTarget = null
                    },
                    modifier = Modifier.testTag("controls_capture_clear"),
                ) { Text("Clear Binding") }
            },
            confirmButton = {
                TextButton(
                    onClick = { captureTarget = null },
                    modifier = Modifier.testTag("controls_capture_cancel"),
                ) { Text("Cancel") }
            },
        )
    }

    // Binding conflict resolution dialog (Overwrite / Swap / Cancel)
    val activeConflict = conflict
    if (activeConflict != null) {
        val inputDesc = when (val c = activeConflict.captured) {
            is CapturedInput.Keyboard -> c.chord.displayLabel()
            is CapturedInput.Gamepad -> KeyChord.keyCodeLabel(c.buttonCode)
        }
        AlertDialog(
            onDismissRequest = { conflict = null },
            title = { Text("Binding Conflict") },
            text = {
                Text(
                    "$inputDesc is already assigned to “${activeConflict.conflictingAction.label}”. Reassign it?",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            dismissButton = {
                TextButton(onClick = { conflict = null }) { Text("Cancel") }
            },
            confirmButton = {
                Button(
                    onClick = {
                        when (val t = activeConflict.target) {
                            is CaptureTarget.KeyboardSlot -> {
                                val chord = (activeConflict.captured as CapturedInput.Keyboard).chord
                                host.updateInputConfig(config.withKeyBinding(t.action, chord, t.slot, replaceConflict = true))
                            }
                            is CaptureTarget.GamepadSlot -> {
                                val btn = (activeConflict.captured as CapturedInput.Gamepad).buttonCode
                                host.updateInputConfig(config.withGamepadBinding(t.action, btn, replaceConflict = true))
                            }
                        }
                        conflict = null
                    },
                    modifier = Modifier.testTag("controls_conflict_overwrite"),
                ) { Text("Overwrite") }
            },
        )
    }
}

@Composable
private fun BindingRow(
    action: WorldAction,
    primaryKey: KeyChord?,
    secondaryKey: KeyChord?,
    gamepadCode: Int,
    onEditPrimary: () -> Unit,
    onEditSecondary: () -> Unit,
    onEditGamepad: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = cs.surfaceContainerLow,
        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.55f)),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = action.label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedHudChip(
                    label = primaryKey?.displayLabel() ?: "Unbound",
                    onClick = onEditPrimary,
                    icon = Icons.Filled.Keyboard,
                    active = primaryKey != null,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("bind_key_primary_${action.name.lowercase()}"),
                )
                ThemedHudChip(
                    label = secondaryKey?.displayLabel() ?: "+ Alt",
                    onClick = onEditSecondary,
                    active = false,
                    modifier = Modifier
                        .weight(0.85f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("bind_key_secondary_${action.name.lowercase()}"),
                )
                ThemedHudChip(
                    label = if (gamepadCode != 0) KeyChord.keyCodeLabel(gamepadCode) else "Pad —",
                    onClick = onEditGamepad,
                    icon = Icons.Filled.Gamepad,
                    active = gamepadCode != 0,
                    accent = cs.secondary,
                    modifier = Modifier
                        .weight(0.95f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("bind_gamepad_${action.name.lowercase()}"),
                )
            }
        }
    }
}
