package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.AttachMoney
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EventSeat
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import java.util.UUID
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Resolve a display label for an in-world object using simulator ObjectProperties, known names,
 * hover text, or a deterministic `#localId` fallback.
 */
internal fun resolveObjectDisplayName(
    obj: SimObject,
    props: ObjectPropertiesInfo?,
    knownNames: Map<UUID, String>,
): String {
    val fullId = obj.fullId
    return props?.name?.takeIf { it.isNotBlank() }
        ?: fullId?.let { knownNames[it] }?.takeIf { it.isNotBlank() }
        ?: obj.text?.lineSequence()?.firstOrNull()?.take(42)?.takeIf { it.isNotBlank() }
        ?: "Object #${obj.localId}"
}

/**
 * Resolve an object's owner name strictly per FAKE_DATA_POLICY: unknown owners render as "—".
 */
internal fun resolveObjectOwnerName(
    obj: SimObject,
    props: ObjectPropertiesInfo?,
    knownNames: Map<UUID, String>,
): String {
    val ownerId = props?.ownerId ?: obj.ownerId ?: return "—"
    if (ownerId.mostSignificantBits == 0L && ownerId.leastSignificantBits == 0L) return "—"
    return knownNames[ownerId]?.takeIf { it.isNotBlank() } ?: "—"
}

internal fun objectGeometryKindLabel(obj: SimObject): String = when {
    obj.sculpt?.kind == SculptKind.MESH -> "Mesh"
    obj.sculpt != null -> "Sculpt"
    obj.pcode == PCode.PRIM -> "Prim"
    else -> "Object (pcode ${obj.pcode})"
}

/**
 * Compact contextual 3D object/avatar sheet shown when the resident taps a target in the 3D
 * viewport (or presses Interact via reticle / keyboard / gamepad). Shows object name, owner,
 * distance, and Touch, Sit/Stand, Buy, Details, Quick-Touch, Edit, and Block/Unblock actions,
 * adapting to all 6 Layout Packs.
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
    val propsMap by session.objectProperties.collectAsState()
    val knownNames by session.knownNames.collectAsState()
    val quickTouch by host.quickTouchEnabled.collectAsState()
    val mutedIds by session.mutedIds.collectAsState()
    val overrides by host.avatarOverrides.collectAsState()
    val cs = MaterialTheme.colorScheme

    val obj = hit.obj
    val targetId = hit.fullId ?: obj.fullId
    val props = if (!hit.isAvatar) {
        (targetId?.let { propsMap[it] }) ?: session.objectPropertiesFor(obj.localId, targetId)
    } else {
        null
    }
    val ownerId = props?.ownerId ?: obj.ownerId
    val creatorId = props?.creatorId

    LaunchedEffect(obj.localId, targetId, hit.isAvatar) {
        if (!hit.isAvatar) {
            session.requestObjectProperties(obj.localId, targetId)
        } else if (targetId != null) {
            session.requestAgentName(targetId)
        }
    }
    LaunchedEffect(ownerId, creatorId) {
        if (ownerId != null) session.requestAgentName(ownerId)
        if (creatorId != null) session.requestAgentName(creatorId)
    }

    val displayName = if (hit.isAvatar) {
        targetId?.let { knownNames[it] }?.takeIf { it.isNotBlank() } ?: "Resident #${obj.localId}"
    } else {
        resolveObjectDisplayName(obj, props, knownNames)
    }
    val ownerName = resolveObjectOwnerName(obj, props, knownNames)

    val initEuler = remember(hit.obj.localId) {
        quatToEulerDegrees(obj.rotation.x, obj.rotation.y, obj.rotation.z, obj.rotation.w)
    }

    var showDetails by remember(hit) { mutableStateOf(false) }
    var showPay by remember(hit) { mutableStateOf(false) }
    var showBuyConfirm by remember(hit) { mutableStateOf(false) }
    var payAmount by remember(hit) { mutableStateOf("10") }
    var showEdit by remember(hit) { mutableStateOf(false) }
    var editName by remember(hit, props?.name) { mutableStateOf(props?.name?.ifBlank { displayName } ?: displayName) }
    var editDesc by remember(hit, props?.description) { mutableStateOf(props?.description.orEmpty()) }
    var editX by remember(hit) { mutableStateOf("%.2f".format(obj.position.x)) }
    var editY by remember(hit) { mutableStateOf("%.2f".format(obj.position.y)) }
    var editZ by remember(hit) { mutableStateOf("%.2f".format(obj.position.z)) }
    var rotX by remember(hit) { mutableStateOf("%.1f".format(initEuler.x)) }
    var rotY by remember(hit) { mutableStateOf("%.1f".format(initEuler.y)) }
    var rotZ by remember(hit) { mutableStateOf("%.1f".format(initEuler.z)) }
    var scaleFactor by remember(hit) { mutableStateOf("1.0") }
    var showProfile by remember(hit) { mutableStateOf(false) }
    var statusMsg by remember(hit) { mutableStateOf<String?>(null) }

    ThemedToolPanel(
        title = displayName,
        subtitle = buildString {
            if (hit.isAvatar) {
                append("Resident · %.1f m".format(hit.distance))
            } else {
                append("Owner: $ownerName · %.1f m · Face ${hit.faceIndex}".format(hit.distance))
                if (props?.isForSale == true) {
                    append(" · For Sale L$${props.salePrice} (${props.saleTypeLabel})")
                }
            }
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
                maxLines = 2,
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
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
            val touchLabel = props?.touchName?.takeIf { it.isNotBlank() } ?: "Touch"
            val sitLabel = props?.sitName?.takeIf { it.isNotBlank() } ?: "Sit"

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ThemedHudChip(
                    label = touchLabel,
                    icon = Icons.Filled.TouchApp,
                    active = true,
                    onClick = {
                        session.touchObject(obj.localId, hit.faceIndex, hit.worldPoint, hit.uv, hit.st)
                        statusMsg = "Touched face ${hit.faceIndex}"
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_touch"),
                )
                if (isSeated) {
                    ThemedHudChip(
                        label = "Stand",
                        icon = Icons.Filled.EventSeat,
                        active = true,
                        accent = cs.tertiary,
                        onClick = {
                            session.standUp()
                            statusMsg = "Standing up"
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_stand"),
                    )
                } else if (targetId != null) {
                    ThemedHudChip(
                        label = sitLabel,
                        icon = Icons.Filled.EventSeat,
                        onClick = {
                            val ok = session.sitOn(targetId)
                            statusMsg = if (ok) "Sitting on $displayName" else "Sit blocked by RLVa"
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_sit"),
                    )
                }
                if (props?.isForSale == true) {
                    ThemedHudChip(
                        label = "Buy L$${props.salePrice}",
                        icon = Icons.Filled.ShoppingCart,
                        accent = cs.secondary,
                        active = showBuyConfirm,
                        onClick = {
                            showBuyConfirm = !showBuyConfirm
                            showDetails = false
                            showEdit = false
                            showPay = false
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_buy"),
                    )
                }
                ThemedHudChip(
                    label = "Details",
                    icon = Icons.Filled.Info,
                    active = showDetails,
                    onClick = {
                        showDetails = !showDetails
                        if (showDetails) {
                            showPay = false
                            showBuyConfirm = false
                            showEdit = false
                            session.requestObjectProperties(obj.localId, targetId, force = props == null)
                        }
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_details"),
                )
                ThemedHudChip(
                    label = if (quickTouch) "Quick-Touch: On" else "Quick-Touch",
                    icon = Icons.Filled.Bolt,
                    active = quickTouch,
                    accent = cs.tertiary,
                    onClick = {
                        val next = !quickTouch
                        host.setQuickTouchEnabled(next)
                        statusMsg = if (next) "Quick-Touch enabled (3D taps touch directly)" else "Quick-Touch disabled"
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_quick_touch"),
                )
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
                        onClick = {
                            showPay = !showPay
                            showDetails = false
                            showEdit = false
                            showBuyConfirm = false
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_pay"),
                    )
                }
                ThemedHudChip(
                    label = "Edit",
                    icon = Icons.Filled.Edit,
                    active = showEdit,
                    onClick = {
                        showEdit = !showEdit
                        showPay = false
                        showDetails = false
                        showBuyConfirm = false
                    },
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

        // Inline Buy confirmation drawer
        if (showBuyConfirm && props?.isForSale == true && !hit.isAvatar) {
            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))
            Surface(
                color = cs.secondaryContainer.copy(alpha = 0.6f),
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Buy \"${props.name.ifBlank { displayName }}\"",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            "${props.saleTypeLabel} · L$${props.salePrice}",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                    Button(
                        onClick = {
                            session.buyObject(obj.localId, props.saleType, props.salePrice)
                            statusMsg = "Purchase request sent (L$${props.salePrice})"
                            showBuyConfirm = false
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_buy_confirm"),
                    ) { Text("Confirm L$${props.salePrice}") }
                }
            }
        }

        // Inline Object Details inspection section
        if (showDetails && !hit.isAvatar) {
            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))
            ThemedSectionTitle("Object Details")
            val creatorName = creatorId?.let { id ->
                if (id.mostSignificantBits == 0L && id.leastSignificantBits == 0L) "—"
                else knownNames[id]?.takeIf { it.isNotBlank() } ?: "—"
            } ?: "—"
            ObjectDetailsSummary(
                hit = hit,
                props = props,
                ownerName = ownerName,
                creatorName = creatorName,
            )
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
                        .onFocusChanged { host.worldInput.textInputFocused = it.isFocused }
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

        // Inline Object Edit (Name/Description + Position/Rotation/Scale)
        if (showEdit && !hit.isAvatar) {
            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))
            ThemedSectionTitle("Object Name & Description")
            OutlinedTextField(
                value = editName,
                onValueChange = { editName = it.take(63) },
                label = { Text("Object Name") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { host.worldInput.textInputFocused = it.isFocused }
                    .testTag("world_edit_name_input"),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = editDesc,
                    onValueChange = { editDesc = it.take(127) },
                    label = { Text("Description") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .onFocusChanged { host.worldInput.textInputFocused = it.isFocused }
                        .testTag("world_edit_desc_input"),
                )
                OutlinedButton(
                    onClick = {
                        session.renameObject(obj.localId, editName, editDesc)
                        statusMsg = "Updated name & description"
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_edit_save_meta"),
                ) { Text("Save Info") }
            }

            ThemedSectionTitle("Position, Rotation (°) & Scale")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = editX,
                    onValueChange = { editX = it },
                    label = { Text("Pos X") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .onFocusChanged { host.worldInput.textInputFocused = it.isFocused },
                )
                OutlinedTextField(
                    value = editY,
                    onValueChange = { editY = it },
                    label = { Text("Pos Y") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .onFocusChanged { host.worldInput.textInputFocused = it.isFocused },
                )
                OutlinedTextField(
                    value = editZ,
                    onValueChange = { editZ = it },
                    label = { Text("Pos Z") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .onFocusChanged { host.worldInput.textInputFocused = it.isFocused },
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = rotX,
                    onValueChange = { rotX = it },
                    label = { Text("Rot X°") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .onFocusChanged { host.worldInput.textInputFocused = it.isFocused },
                )
                OutlinedTextField(
                    value = rotY,
                    onValueChange = { rotY = it },
                    label = { Text("Rot Y°") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .onFocusChanged { host.worldInput.textInputFocused = it.isFocused },
                )
                OutlinedTextField(
                    value = rotZ,
                    onValueChange = { rotZ = it },
                    label = { Text("Rot Z°") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .onFocusChanged { host.worldInput.textInputFocused = it.isFocused },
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
                        .onFocusChanged { host.worldInput.textInputFocused = it.isFocused },
                )
                Button(
                    onClick = {
                        val nx = editX.toFloatOrNull() ?: obj.position.x
                        val ny = editY.toFloatOrNull() ?: obj.position.y
                        val nz = editZ.toFloatOrNull() ?: obj.position.z
                        val rx = rotX.toFloatOrNull() ?: initEuler.x
                        val ry = rotY.toFloatOrNull() ?: initEuler.y
                        val rz = rotZ.toFloatOrNull() ?: initEuler.z
                        val packedQuat = eulerDegreesToPackedQuat(rx, ry, rz)
                        val sf = (scaleFactor.toFloatOrNull() ?: 1f).coerceIn(0.05f, 20f)
                        val newScale = Vec3(
                            (obj.scale.x * sf).coerceIn(0.01f, 64f),
                            (obj.scale.y * sf).coerceIn(0.01f, 64f),
                            (obj.scale.z * sf).coerceIn(0.01f, 64f),
                        )
                        session.editObjectTransform(
                            obj.localId,
                            position = Vec3(nx, ny, nz),
                            rotationXyz = packedQuat,
                            scale = newScale,
                        )
                        statusMsg = "Transform update sent"
                        showEdit = false
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_edit_apply"),
                ) { Text("Apply") }
            }
        }

        statusMsg?.let {
            Text(it, style = MaterialTheme.typography.labelMedium, color = cs.primary)
        }
    }

    if (showProfile && targetId != null) {
        ProfileDialog(host = host, id = targetId, name = displayName, onDismiss = { showProfile = false })
    }
}

@Composable
internal fun ObjectDetailsSummary(
    hit: PickHit,
    props: ObjectPropertiesInfo?,
    ownerName: String,
    creatorName: String = "—",
) {
    val cs = MaterialTheme.colorScheme
    val obj = hit.obj
    val targetId = hit.fullId ?: obj.fullId
    val description = props?.description?.takeIf { it.isNotBlank() } ?: "—"
    val kind = objectGeometryKindLabel(obj)
    val traits = buildList {
        if (obj.parentId != 0L) add("Child of #${obj.parentId}") else add("Root")
        if (obj.particles != null) add("Particles")
        if (obj.light != null) add("Light")
        if (obj.isAnimesh) add("Animesh")
        if (props?.isForSale == true) add("For Sale L$${props.salePrice} (${props.saleTypeLabel})")
    }.joinToString(" · ")

    Column(
        modifier = Modifier.fillMaxWidth().testTag("world_object_details_section"),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        DetailRow("Description", description)
        DetailRow("Owner", ownerName)
        DetailRow("Creator", creatorName)
        if (props != null) {
            DetailRow("Your Perms", formatPermMask(props.ownerMask))
            DetailRow("Next Owner", formatPermMask(props.nextOwnerMask))
            DetailRow(
                "Sale",
                if (props.isForSale) "${props.saleTypeLabel} — L$${props.salePrice}" else "Not for sale",
            )
        }
        DetailRow("Distance", "%.2f m".format(hit.distance))
        DetailRow(
            "Hit Face",
            "Face ${hit.faceIndex} · UV (%.2f, %.2f) · ST (%.2f, %.2f)".format(
                hit.uv.x, hit.uv.y, hit.st.x, hit.st.y,
            ),
        )
        DetailRow("Geometry", "$kind · %.2f × %.2f × %.2f m".format(obj.scale.x, obj.scale.y, obj.scale.z))
        DetailRow("Position", "(%.1f, %.1f, %.1f)".format(hit.worldPoint.x, hit.worldPoint.y, hit.worldPoint.z))
        DetailRow("Traits", traits)
        Text(
            text = "UUID: ${targetId?.toString() ?: "—"}",
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
        )
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
            modifier = Modifier.weight(0.34f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurface,
            modifier = Modifier.weight(0.66f),
        )
    }
}

/**
 * Accessible modal Object Details dialog shared with the nearby Objects screen.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ObjectDetailsDialog(
    host: ViewerHost,
    hit: PickHit,
    onDismiss: () -> Unit,
) {
    val session = host.session
    val isSeated by session.isSeated.collectAsState()
    val propsMap by session.objectProperties.collectAsState()
    val knownNames by session.knownNames.collectAsState()
    val obj = hit.obj
    val targetId = hit.fullId ?: obj.fullId
    val props = (targetId?.let { propsMap[it] }) ?: session.objectPropertiesFor(obj.localId, targetId)
    val ownerId = props?.ownerId ?: obj.ownerId
    val creatorId = props?.creatorId

    LaunchedEffect(obj.localId, targetId) {
        session.requestObjectProperties(obj.localId, targetId)
    }
    LaunchedEffect(ownerId, creatorId) {
        if (ownerId != null) session.requestAgentName(ownerId)
        if (creatorId != null) session.requestAgentName(creatorId)
    }

    val displayName = resolveObjectDisplayName(obj, props, knownNames)
    val ownerName = resolveObjectOwnerName(obj, props, knownNames)
    val creatorName = creatorId?.let { id ->
        if (id.mostSignificantBits == 0L && id.leastSignificantBits == 0L) "—"
        else knownNames[id]?.takeIf { it.isNotBlank() } ?: "—"
    } ?: "—"
    var feedback by remember(hit) { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) { Text("Close") }
        },
        title = { Text(displayName) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ObjectDetailsSummary(
                    hit = hit,
                    props = props,
                    ownerName = ownerName,
                    creatorName = creatorName,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = {
                            session.touchObject(obj.localId, hit.faceIndex, hit.worldPoint, hit.uv, hit.st)
                            feedback = "Touched $displayName"
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("object_dialog_touch"),
                    ) { Text(props?.touchName?.takeIf { it.isNotBlank() } ?: "Touch") }

                    if (isSeated) {
                        OutlinedButton(
                            onClick = {
                                session.standUp()
                                feedback = "Standing up"
                            },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("object_dialog_stand"),
                        ) { Text("Stand") }
                    } else if (targetId != null) {
                        OutlinedButton(
                            onClick = {
                                val ok = session.sitOn(targetId)
                                feedback = if (ok) "Sitting on $displayName" else "Sit blocked by RLVa"
                            },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("object_dialog_sit"),
                        ) { Text(props?.sitName?.takeIf { it.isNotBlank() } ?: "Sit") }
                    }

                    OutlinedButton(
                        onClick = {
                            host.setActiveBeacon(WorldBeacon(displayName, hit.worldPoint, obj.localId))
                            feedback = "3D Beacon set"
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("object_dialog_beacon"),
                    ) { Text("Beacon") }
                }
                feedback?.let {
                    Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
        },
    )
}

private fun formatPermMask(mask: Long): String {
    val parts = buildList {
        if ((mask and 0x00004000L) != 0L) add("Modify")
        if ((mask and 0x00008000L) != 0L) add("Copy")
        if ((mask and 0x00002000L) != 0L) add("Transfer")
    }
    return if (parts.isEmpty()) "None" else parts.joinToString(" · ")
}

private fun quatToEulerDegrees(x: Float, y: Float, z: Float, w: Float): Vec3 {
    val sinr = 2.0 * (w * x + y * z)
    val cosr = 1.0 - 2.0 * (x * x + y * y)
    val roll = Math.toDegrees(atan2(sinr, cosr)).toFloat()

    val sinp = 2.0 * (w * y - z * x)
    val pitch = if (kotlin.math.abs(sinp) >= 1.0) {
        Math.toDegrees(Math.copySign(Math.PI / 2.0, sinp)).toFloat()
    } else {
        Math.toDegrees(asin(sinp)).toFloat()
    }

    val siny = 2.0 * (w * z + x * y)
    val cosy = 1.0 - 2.0 * (y * y + z * z)
    val yaw = Math.toDegrees(atan2(siny, cosy)).toFloat()
    return Vec3(roll, pitch, yaw)
}

private fun eulerDegreesToPackedQuat(rxDeg: Float, ryDeg: Float, rzDeg: Float): Vec3 {
    val hr = Math.toRadians(rxDeg.toDouble()) * 0.5
    val hp = Math.toRadians(ryDeg.toDouble()) * 0.5
    val hy = Math.toRadians(rzDeg.toDouble()) * 0.5
    val cr = cos(hr); val sr = sin(hr)
    val cp = cos(hp); val sp = sin(hp)
    val cy = cos(hy); val sy = sin(hy)

    var qw = cr * cp * cy + sr * sp * sy
    var qx = sr * cp * cy - cr * sp * sy
    var qy = cr * sp * cy + sr * cp * sy
    var qz = cr * cp * sy - sr * sp * cy
    val len = sqrt(qw * qw + qx * qx + qy * qy + qz * qz).takeIf { it > 1e-8 } ?: 1.0
    qw /= len; qx /= len; qy /= len; qz /= len
    if (qw < 0.0) {
        qx = -qx; qy = -qy; qz = -qz
    }
    return Vec3(qx.toFloat(), qy.toFloat(), qz.toFloat())
}
