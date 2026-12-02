package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.AttachMoney
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EventSeat
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.worldTextInputFocus

/**
 * Contextual 3D interaction panel shown when the resident taps an in-world prim, mesh, or avatar
 * (or presses Interact via reticle / keyboard / gamepad). Adapts natively to all 6 Layout Packs.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WorldActionSheet(
    host: ViewerHost,
    hit: PickHit,
    avatarComplexity: AvatarComplexityReport?,
    onFocusCamera: (Vec3) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val session = host.session
    val isSeated by session.isSeated.collectAsState()
    val mutedIds by session.mutedIds.collectAsState()
    val overrides by host.avatarOverrides.collectAsState()
    val cs = MaterialTheme.colorScheme

    val obj = hit.obj
    val targetId = hit.fullId ?: obj.fullId
    val displayName = remember(hit.obj.localId, targetId) {
        targetId?.let { session.knownName(it) }
            ?: obj.text?.lineSequence()?.firstOrNull()?.take(42)?.takeIf { it.isNotBlank() }
            ?: if (hit.isAvatar) "Resident #${obj.localId}" else "Object #${obj.localId}"
    }

    var showPay by remember(hit) { mutableStateOf(false) }
    var payAmount by remember(hit) { mutableStateOf("10") }
    var showEdit by remember(hit) { mutableStateOf(false) }
    var editX by remember(hit) { mutableStateOf("%.2f".format(obj.position.x)) }
    var editY by remember(hit) { mutableStateOf("%.2f".format(obj.position.y)) }
    var editZ by remember(hit) { mutableStateOf("%.2f".format(obj.position.z)) }
    var scaleFactor by remember(hit) { mutableStateOf("1.0") }
    var showProfile by remember(hit) { mutableStateOf(false) }
    var statusMsg by remember(hit) { mutableStateOf<String?>(null) }

    DisposableEffect(host.worldInput) {
        onDispose {
            host.worldInput.textInputFocused = false
        }
    }

    ThemedToolPanel(
        title = displayName,
        subtitle = buildString {
            append(if (hit.isAvatar) "Resident" else "In-World Object")
            append(" · %.1f m".format(hit.distance))
            if (!hit.isAvatar) append(" · Face ${hit.faceIndex}")
        },
        accentColor = if (hit.isAvatar) cs.secondary else cs.primary,
        onClose = onDismiss,
        modifier = modifier.testTag("world_action_sheet"),
    ) {
        if (!obj.text.isNullOrBlank()) {
            Text(
                text = obj.text.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                maxLines = 3,
            )
        }

        if (hit.isAvatar) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (targetId != null) {
                    ThemedHudChip(
                        label = "Profile",
                        icon = Icons.Filled.Person,
                        onClick = { showProfile = true },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_profile"),
                    )
                    ThemedHudChip(
                        label = "IM",
                        icon = Icons.AutoMirrored.Filled.Chat,
                        onClick = {
                            host.imTarget.value = targetId to displayName
                            onDismiss()
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_im"),
                    )
                    ThemedHudChip(
                        label = "Offer TP",
                        icon = Icons.Filled.TravelExplore,
                        onClick = {
                            session.offerTeleport(targetId)
                            statusMsg = "Teleport offer sent"
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_offer_tp"),
                    )
                    ThemedHudChip(
                        label = "Add Friend",
                        icon = Icons.Filled.PersonAdd,
                        onClick = {
                            session.sendFriendRequest(targetId)
                            statusMsg = "Friend request sent"
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_add_friend"),
                    )
                    ThemedHudChip(
                        label = "Pay L$",
                        icon = Icons.Filled.AttachMoney,
                        active = showPay,
                        onClick = { showPay = !showPay },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_pay"),
                    )
                }
                ThemedHudChip(
                    label = "Focus",
                    icon = Icons.Filled.CenterFocusStrong,
                    onClick = { onFocusCamera(hit.worldPoint) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_focus"),
                )
                ThemedHudChip(
                    label = "Beacon",
                    icon = Icons.Filled.Explore,
                    onClick = {
                        host.setActiveBeacon(WorldBeacon(displayName, hit.worldPoint, obj.localId))
                        statusMsg = "3D Beacon set"
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_beacon"),
                )
                if (targetId != null && targetId != session.selfId) {
                    val isMuted = targetId in mutedIds
                    ThemedHudChip(
                        label = if (isMuted) "Unblock" else "Block",
                        icon = Icons.Filled.Block,
                        accent = if (isMuted) cs.primary else cs.error,
                        onClick = {
                            if (isMuted) {
                                session.unmuteEntity(targetId, displayName)
                                statusMsg = "Resident unblocked"
                            } else {
                                session.muteEntity(targetId, displayName, isObject = false)
                                statusMsg = "Resident blocked"
                            }
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_mute"),
                    )
                }
            }

            if (targetId != null) {
                HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))
                val arcLabel = avatarComplexity?.let {
                    "ARC ${it.score} · ${it.attachmentCount} attachments" + if (it.isJellyDoll) " (JellyDoll)" else ""
                } ?: "Avatar Rendering Override"
                ThemedSectionTitle(arcLabel)
                val curOverride = overrides[targetId] ?: AvatarRenderOverride.AUTO
                Row(
                    modifier = Modifier.selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for ((ov, lbl) in listOf(
                        AvatarRenderOverride.AUTO to "Auto",
                        AvatarRenderOverride.ALWAYS_RENDER to "Always Render",
                        AvatarRenderOverride.ALWAYS_JELLYDOLL to "JellyDoll",
                    )) {
                        FilterChip(
                            selected = curOverride == ov,
                            onClick = { host.setAvatarOverride(targetId, ov) },
                            label = { Text(lbl) },
                            modifier = Modifier.testTag("avatar_override_${ov.name.lowercase()}"),
                        )
                    }
                }
            }
        } else {
            // In-world object actions
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ThemedHudChip(
                    label = "Touch",
                    icon = Icons.Filled.TouchApp,
                    active = true,
                    onClick = {
                        session.touchObject(obj.localId, hit.faceIndex, hit.worldPoint, hit.uv, Vec3.ZERO)
                        statusMsg = "Touched object"
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_touch"),
                )
                if (isSeated) {
                    ThemedHudChip(
                        label = "Stand Up",
                        icon = Icons.Filled.EventSeat,
                        onClick = {
                            session.standUp()
                            statusMsg = "Standing up"
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_stand"),
                    )
                } else if (targetId != null) {
                    ThemedHudChip(
                        label = "Sit Here",
                        icon = Icons.Filled.EventSeat,
                        onClick = {
                            val ok = session.sitOn(targetId)
                            statusMsg = if (ok) "Sitting on object" else "Blocked by RLVa"
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_sit"),
                    )
                }
                ThemedHudChip(
                    label = "Focus",
                    icon = Icons.Filled.CenterFocusStrong,
                    onClick = { onFocusCamera(hit.worldPoint) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_focus"),
                )
                ThemedHudChip(
                    label = "Beacon",
                    icon = Icons.Filled.Explore,
                    onClick = {
                        host.setActiveBeacon(WorldBeacon(displayName, hit.worldPoint, obj.localId))
                        statusMsg = "3D Beacon set"
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_beacon"),
                )
                if (targetId != null) {
                    ThemedHudChip(
                        label = "Pay L$",
                        icon = Icons.Filled.AttachMoney,
                        active = showPay,
                        onClick = { showPay = !showPay; showEdit = false },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_pay"),
                    )
                }
                ThemedHudChip(
                    label = "Edit",
                    icon = Icons.Filled.Edit,
                    active = showEdit,
                    onClick = { showEdit = !showEdit; showPay = false },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_edit"),
                )
                ThemedHudChip(
                    label = "Take",
                    icon = Icons.Filled.Inventory2,
                    onClick = {
                        session.takeObject(obj.localId)
                        statusMsg = "Take request sent"
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_take"),
                )
                ThemedHudChip(
                    label = "Delete",
                    icon = Icons.Filled.Delete,
                    accent = cs.error,
                    onClick = {
                        session.deleteObject(obj.localId)
                        onDismiss()
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_delete"),
                )
                if (targetId != null) {
                    val isMuted = targetId in mutedIds
                    ThemedHudChip(
                        label = if (isMuted) "Unblock" else "Block",
                        icon = Icons.Filled.Block,
                        accent = if (isMuted) cs.primary else cs.error,
                        onClick = {
                            if (isMuted) {
                                session.unmuteEntity(targetId, displayName)
                                statusMsg = "Object unblocked"
                            } else {
                                session.muteEntity(targetId, displayName, isObject = true)
                                statusMsg = "Object blocked"
                            }
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_mute"),
                    )
                }
            }
        }

        // Inline Pay L$ drawer
        if (showPay && targetId != null) {
            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = payAmount,
                    onValueChange = { payAmount = it.filter(Char::isDigit).take(7) },
                    label = { Text("L$ Amount") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .weight(1f)
                        .worldTextInputFocus(host.worldInput)
                        .testTag("world_pay_amount_input"),
                )
                Button(
                    enabled = (payAmount.toIntOrNull() ?: 0) > 0,
                    onClick = {
                        val amt = payAmount.toIntOrNull() ?: return@Button
                        session.payObject(targetId, amt, isResident = hit.isAvatar, description = displayName)
                        statusMsg = "Paid L$ $amt"
                        showPay = false
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_pay_confirm"),
                ) { Text("Pay") }
            }
        }

        // Inline Quick Transform Edit (Position & Scale)
        if (showEdit && !hit.isAvatar) {
            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))
            ThemedSectionTitle("Quick Transform")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = editX,
                    onValueChange = { editX = it },
                    label = { Text("X") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .worldTextInputFocus(host.worldInput),
                )
                OutlinedTextField(
                    value = editY,
                    onValueChange = { editY = it },
                    label = { Text("Y") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .worldTextInputFocus(host.worldInput),
                )
                OutlinedTextField(
                    value = editZ,
                    onValueChange = { editZ = it },
                    label = { Text("Z") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .worldTextInputFocus(host.worldInput),
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                OutlinedTextField(
                    value = scaleFactor,
                    onValueChange = { scaleFactor = it },
                    label = { Text("Scale ×") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .worldTextInputFocus(host.worldInput),
                )
                Button(
                    onClick = {
                        val nx = editX.toFloatOrNull() ?: obj.position.x
                        val ny = editY.toFloatOrNull() ?: obj.position.y
                        val nz = editZ.toFloatOrNull() ?: obj.position.z
                        val sf = (scaleFactor.toFloatOrNull() ?: 1f).coerceIn(0.05f, 20f)
                        val newScale = Vec3(
                            (obj.scale.x * sf).coerceIn(0.01f, 64f),
                            (obj.scale.y * sf).coerceIn(0.01f, 64f),
                            (obj.scale.z * sf).coerceIn(0.01f, 64f),
                        )
                        session.editObjectTransform(obj.localId, position = Vec3(nx, ny, nz), scale = newScale)
                        statusMsg = "Transform update sent"
                        showEdit = false
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_edit_apply"),
                ) { Text("Apply") }
            }
        }

        statusMsg?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.labelMedium,
                color = cs.primary,
                modifier = Modifier.linkpointPoliteStatus(),
            )
        }
    }

    if (showProfile && targetId != null) {
        ProfileDialog(host = host, id = targetId, name = displayName, onDismiss = { showProfile = false })
    }
}
