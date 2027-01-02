package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.scene.ChatDeliveryMode
import app.linkpoint.core.scene.DoorMotionMode
import app.linkpoint.core.scene.InteractionAccess
import app.linkpoint.core.scene.InteractionAction
import app.linkpoint.core.scene.InteractionActionKind
import app.linkpoint.core.scene.InteractionAxis
import app.linkpoint.core.scene.InteractionBlueprint
import app.linkpoint.core.scene.InteractionColor
import app.linkpoint.core.scene.InteractionLslGenerator
import app.linkpoint.core.scene.InteractionTriggerType
import app.linkpoint.core.scene.ParticlePreset
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlin.math.roundToInt
import app.linkpoint.feature.buildstudio.R as BuildStudioR

@Composable
internal fun InteractionActionCard(
    action: InteractionAction,
    primItems: List<TaskInventoryItem>,
    listSpacing: Dp,
    host: ViewerHost?,
    onUpdate: (InteractionAction) -> Unit,
    onRemove: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("interaction_action_card_${action.id}"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(listSpacing),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(listSpacing),
            ) {
                Icon(
                    imageVector = interactionActionIcon(action.kind),
                    contentDescription = null,
                    tint = if (action.enabled) cs.primary else cs.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = interactionActionTitle(action.kind),
                    style = MaterialTheme.typography.titleMedium,
                    color = if (action.enabled) cs.onSurface else cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                ThemedSwitch(
                    checked = action.enabled,
                    onCheckedChange = { enabled -> onUpdate(action.withEnabled(enabled)) },
                    modifier = Modifier.testTag("interaction_action_toggle_${action.id}"),
                )
                ThemedIconButton(
                    onClick = onRemove,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("interaction_action_remove_${action.id}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Trash,
                        contentDescription = stringResource(BuildStudioR.string.world_build_studio_interaction_action_remove_cd),
                        tint = cs.onSurfaceVariant,
                    )
                }
            }

            if (action.enabled) {
                InteractionActionBody(
                    action = action,
                    primItems = primItems,
                    listSpacing = listSpacing,
                    host = host,
                    onUpdate = onUpdate,
                )
            }
        }
    }
}

@Composable
private fun InteractionActionBody(
    action: InteractionAction,
    primItems: List<TaskInventoryItem>,
    listSpacing: Dp,
    host: ViewerHost?,
    onUpdate: (InteractionAction) -> Unit,
) {
    when (action) {
        is InteractionAction.TogglePointLight -> TogglePointLightActionBody(
            action = action,
            onUpdate = onUpdate,
        )

        is InteractionAction.ToggleGlow -> ToggleGlowActionBody(
            action = action,
            onUpdate = onUpdate,
        )

        is InteractionAction.DoorMotion -> DoorMotionActionBody(
            action = action,
            listSpacing = listSpacing,
            onUpdate = onUpdate,
        )

        is InteractionAction.ChatMessage -> ChatMessageActionBody(
            action = action,
            listSpacing = listSpacing,
            host = host,
            onUpdate = onUpdate,
        )

        is InteractionAction.SetHoverText -> SetHoverTextActionBody(
            action = action,
            host = host,
            onUpdate = onUpdate,
        )

        is InteractionAction.GiveInventoryItem -> GiveInventoryItemActionBody(
            action = action,
            primItems = primItems,
            listSpacing = listSpacing,
            host = host,
            onUpdate = onUpdate,
        )

        is InteractionAction.PlaySound -> PlaySoundActionBody(
            action = action,
            primItems = primItems,
            listSpacing = listSpacing,
            host = host,
            onUpdate = onUpdate,
        )

        is InteractionAction.TriggerParticlePreset -> TriggerParticlePresetActionBody(
            action = action,
            listSpacing = listSpacing,
            onUpdate = onUpdate,
        )
    }
}

@Composable
private fun TogglePointLightActionBody(
    action: InteractionAction.TogglePointLight,
    onUpdate: (InteractionAction) -> Unit,
) {
    val metersFormat = stringResource(BuildStudioR.string.world_build_studio_interaction_meters_format, "%1\$s")
    ThemedLabeledSlider(
        label = stringResource(BuildStudioR.string.world_build_studio_interaction_action_light_radius),
        value = action.radiusMeters.coerceIn(1f, InteractionLslGenerator.MAX_LIGHT_RADIUS_M),
        onValueChange = { onUpdate(action.copy(radiusMeters = (it * 2f).roundToInt() / 2f)) },
        valueRange = 1f..InteractionLslGenerator.MAX_LIGHT_RADIUS_M,
        valueFormatter = { v ->
            metersFormat.replace("%1\$s", LocaleFormatters.formatDecimal(v, decimals = 1))
        },
        modifier = Modifier.testTag("interaction_light_radius_${action.id}"),
    )
    ThemedHorizontalDivider()
    InteractionColorPickerRow(
        label = stringResource(BuildStudioR.string.world_build_studio_interaction_action_light_color),
        selected = action.color,
        testTag = "interaction_light_color_${action.id}",
        onSelect = { onUpdate(action.copy(color = it)) },
    )
}

@Composable
private fun ToggleGlowActionBody(
    action: InteractionAction.ToggleGlow,
    onUpdate: (InteractionAction) -> Unit,
) {
    ThemedLabeledSlider(
        label = stringResource(BuildStudioR.string.world_build_studio_interaction_action_glow_intensity),
        value = action.intensity.coerceIn(0f, 1f),
        onValueChange = { onUpdate(action.copy(intensity = (it * 20f).roundToInt() / 20f)) },
        valueRange = 0f..1f,
        valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
        modifier = Modifier.testTag("interaction_glow_intensity_${action.id}"),
    )
}

@Composable
private fun DoorMotionActionBody(
    action: InteractionAction.DoorMotion,
    listSpacing: Dp,
    onUpdate: (InteractionAction) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(listSpacing),
        verticalArrangement = Arrangement.spacedBy(listSpacing),
    ) {
        ThemedChip(
            selected = action.mode == DoorMotionMode.SWING,
            onClick = { onUpdate(action.copy(mode = DoorMotionMode.SWING)) },
            label = stringResource(BuildStudioR.string.world_build_studio_interaction_action_door_mode_swing),
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("interaction_door_mode_swing_${action.id}"),
        )
        ThemedChip(
            selected = action.mode == DoorMotionMode.SLIDE,
            onClick = { onUpdate(action.copy(mode = DoorMotionMode.SLIDE)) },
            label = stringResource(BuildStudioR.string.world_build_studio_interaction_action_door_mode_slide),
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("interaction_door_mode_slide_${action.id}"),
        )
    }

    if (action.mode == DoorMotionMode.SWING) {
        val degTemplate = stringResource(BuildStudioR.string.world_build_studio_interaction_degrees_format, 0)
        ThemedLabeledSlider(
            label = stringResource(BuildStudioR.string.world_build_studio_interaction_action_door_angle),
            value = action.swingAngleDegrees.coerceIn(
                InteractionLslGenerator.MIN_SWING_ANGLE_DEG,
                InteractionLslGenerator.MAX_SWING_ANGLE_DEG,
            ),
            onValueChange = { onUpdate(action.copy(swingAngleDegrees = (it / 5f).roundToInt() * 5f)) },
            valueRange = InteractionLslGenerator.MIN_SWING_ANGLE_DEG..InteractionLslGenerator.MAX_SWING_ANGLE_DEG,
            valueFormatter = { v -> degTemplate.replace("0", v.roundToInt().toString()) },
            modifier = Modifier.testTag("interaction_door_angle_${action.id}"),
        )
    } else {
        val metersFormat = stringResource(BuildStudioR.string.world_build_studio_interaction_meters_format, "%1\$s")
        ThemedLabeledSlider(
            label = stringResource(BuildStudioR.string.world_build_studio_interaction_action_door_distance),
            value = action.slideDistanceMeters.coerceIn(
                InteractionLslGenerator.MIN_SLIDE_DISTANCE_M,
                InteractionLslGenerator.MAX_SLIDE_DISTANCE_M,
            ),
            onValueChange = { onUpdate(action.copy(slideDistanceMeters = (it * 4f).roundToInt() / 4f)) },
            valueRange = InteractionLslGenerator.MIN_SLIDE_DISTANCE_M..InteractionLslGenerator.MAX_SLIDE_DISTANCE_M,
            valueFormatter = { v ->
                metersFormat.replace("%1\$s", LocaleFormatters.formatDecimal(v, decimals = 2))
            },
            modifier = Modifier.testTag("interaction_door_distance_${action.id}"),
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(listSpacing),
    ) {
        Text(
            text = stringResource(BuildStudioR.string.world_build_studio_interaction_action_door_axis),
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        for (axis in InteractionAxis.entries) {
            ThemedChip(
                selected = action.axis == axis,
                onClick = { onUpdate(action.copy(axis = axis)) },
                label = axis.name,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("interaction_door_axis_${axis.id}_${action.id}"),
            )
        }
    }
}

@Composable
private fun ChatMessageActionBody(
    action: InteractionAction.ChatMessage,
    listSpacing: Dp,
    host: ViewerHost?,
    onUpdate: (InteractionAction) -> Unit,
) {
    var channelText by remember(action.id, action.channel) { mutableStateOf(action.channel.toString()) }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(listSpacing),
        verticalArrangement = Arrangement.spacedBy(listSpacing),
    ) {
        ThemedChip(
            selected = action.delivery == ChatDeliveryMode.SAY,
            onClick = { onUpdate(action.copy(delivery = ChatDeliveryMode.SAY)) },
            label = stringResource(BuildStudioR.string.world_build_studio_interaction_action_chat_delivery_say),
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("interaction_chat_say_${action.id}"),
        )
        ThemedChip(
            selected = action.delivery == ChatDeliveryMode.WHISPER,
            onClick = { onUpdate(action.copy(delivery = ChatDeliveryMode.WHISPER)) },
            label = stringResource(BuildStudioR.string.world_build_studio_interaction_action_chat_delivery_whisper),
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("interaction_chat_whisper_${action.id}"),
        )
    }
    ThemedTextField(
        value = action.message,
        onValueChange = { onUpdate(action.copy(message = it)) },
        label = { Text(stringResource(BuildStudioR.string.world_build_studio_interaction_action_chat_message)) },
        singleLine = false,
        maxLines = 3,
        modifier = Modifier
            .fillMaxWidth()
            .then(host?.worldInput?.let { Modifier.worldTextInputFocus(it) } ?: Modifier)
            .testTag("interaction_chat_message_${action.id}"),
    )
    ThemedTextField(
        value = channelText,
        onValueChange = { raw ->
            channelText = raw
            raw.trim().toIntOrNull()?.let { parsed ->
                onUpdate(action.copy(channel = parsed))
            }
        },
        label = { Text(stringResource(BuildStudioR.string.world_build_studio_interaction_action_chat_channel)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier
            .fillMaxWidth()
            .then(host?.worldInput?.let { Modifier.worldTextInputFocus(it) } ?: Modifier)
            .testTag("interaction_chat_channel_${action.id}"),
    )
}

@Composable
private fun SetHoverTextActionBody(
    action: InteractionAction.SetHoverText,
    host: ViewerHost?,
    onUpdate: (InteractionAction) -> Unit,
) {
    ThemedTextField(
        value = action.text,
        onValueChange = { onUpdate(action.copy(text = it)) },
        label = { Text(stringResource(BuildStudioR.string.world_build_studio_interaction_action_hover_text_label)) },
        singleLine = false,
        maxLines = 3,
        modifier = Modifier
            .fillMaxWidth()
            .then(host?.worldInput?.let { Modifier.worldTextInputFocus(it) } ?: Modifier)
            .testTag("interaction_hover_text_${action.id}"),
    )
    ThemedLabeledSlider(
        label = stringResource(BuildStudioR.string.world_build_studio_interaction_action_hover_opacity),
        value = action.opacity.coerceIn(0f, 1f),
        onValueChange = { onUpdate(action.copy(opacity = (it * 20f).roundToInt() / 20f)) },
        valueRange = 0f..1f,
        valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
        modifier = Modifier.testTag("interaction_hover_opacity_${action.id}"),
    )
    ThemedHorizontalDivider()
    InteractionColorPickerRow(
        label = stringResource(BuildStudioR.string.world_build_studio_interaction_action_light_color),
        selected = action.color,
        testTag = "interaction_hover_color_${action.id}",
        onSelect = { onUpdate(action.copy(color = it)) },
    )
}

@Composable
private fun GiveInventoryItemActionBody(
    action: InteractionAction.GiveInventoryItem,
    primItems: List<TaskInventoryItem>,
    listSpacing: Dp,
    host: ViewerHost?,
    onUpdate: (InteractionAction) -> Unit,
) {
    val nonScriptItems = remember(primItems) { primItems.filter { !it.isScript } }
    ThemedTextField(
        value = action.itemName,
        onValueChange = { onUpdate(action.copy(itemName = it)) },
        label = { Text(stringResource(BuildStudioR.string.world_build_studio_interaction_action_give_item_label)) },
        supportingText = {
            Text(stringResource(BuildStudioR.string.world_build_studio_interaction_action_give_auto_hint))
        },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .then(host?.worldInput?.let { Modifier.worldTextInputFocus(it) } ?: Modifier)
            .testTag("interaction_give_item_${action.id}"),
    )
    if (nonScriptItems.isNotEmpty()) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(listSpacing),
            verticalArrangement = Arrangement.spacedBy(listSpacing),
        ) {
            for (invItem in nonScriptItems.take(8)) {
                ThemedChip(
                    selected = action.itemName == invItem.name,
                    onClick = { onUpdate(action.copy(itemName = invItem.name)) },
                    label = invItem.name,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                )
            }
        }
    }
}

@Composable
private fun PlaySoundActionBody(
    action: InteractionAction.PlaySound,
    primItems: List<TaskInventoryItem>,
    listSpacing: Dp,
    host: ViewerHost?,
    onUpdate: (InteractionAction) -> Unit,
) {
    val soundItems = remember(primItems) { primItems.filter { it.assetType == 1 } }
    val percentTemplate = stringResource(BuildStudioR.string.world_build_studio_interaction_percent_format, 0)
    ThemedTextField(
        value = action.soundName,
        onValueChange = { onUpdate(action.copy(soundName = it)) },
        label = { Text(stringResource(BuildStudioR.string.world_build_studio_interaction_action_sound_label)) },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .then(host?.worldInput?.let { Modifier.worldTextInputFocus(it) } ?: Modifier)
            .testTag("interaction_sound_name_${action.id}"),
    )
    if (soundItems.isNotEmpty()) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(listSpacing),
            verticalArrangement = Arrangement.spacedBy(listSpacing),
        ) {
            for (soundItem in soundItems.take(6)) {
                ThemedChip(
                    selected = action.soundName == soundItem.name,
                    onClick = { onUpdate(action.copy(soundName = soundItem.name)) },
                    label = soundItem.name,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                )
            }
        }
    }
    ThemedLabeledSlider(
        label = stringResource(BuildStudioR.string.world_build_studio_interaction_action_sound_volume),
        value = action.volume.coerceIn(0f, 1f),
        onValueChange = { onUpdate(action.copy(volume = (it * 20f).roundToInt() / 20f)) },
        valueRange = 0f..1f,
        valueFormatter = { v -> percentTemplate.replace("0", (v * 100f).roundToInt().toString()) },
        modifier = Modifier.testTag("interaction_sound_volume_${action.id}"),
    )
}

@Composable
private fun TriggerParticlePresetActionBody(
    action: InteractionAction.TriggerParticlePreset,
    listSpacing: Dp,
    onUpdate: (InteractionAction) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Text(
        text = stringResource(BuildStudioR.string.world_build_studio_interaction_action_particles_preset),
        style = MaterialTheme.typography.labelMedium,
        color = cs.onSurfaceVariant,
    )
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(listSpacing),
        verticalArrangement = Arrangement.spacedBy(listSpacing),
    ) {
        for (preset in ParticlePreset.entries) {
            ThemedChip(
                selected = action.preset == preset,
                onClick = { onUpdate(action.copy(preset = preset)) },
                label = interactionParticlePresetLabel(preset),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("interaction_particle_preset_${preset.id}_${action.id}"),
            )
        }
    }
    ThemedSwitchRow(
        title = stringResource(BuildStudioR.string.world_build_studio_interaction_action_particles_toggle),
        checked = action.toggleOnTrigger,
        onCheckedChange = { onUpdate(action.copy(toggleOnTrigger = it)) },
        modifier = Modifier.testTag("interaction_particle_toggle_${action.id}"),
    )
}

@Composable
private fun InteractionColorPickerRow(
    label: String,
    selected: InteractionColor,
    testTag: String,
    onSelect: (InteractionColor) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var menuExpanded by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
        )
        Box {
            ThemedButton(
                onClick = { menuExpanded = true },
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag(testTag),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    ThemedSurface(
                        containerColor = Color(selected.argb),
                        shape = LocalLinkpointLook.current.badgeShape,
                        modifier = Modifier.size(18.dp),
                    ) {}
                    Text(
                        text = interactionColorLabel(selected),
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            ThemedDropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
            ) {
                for (color in InteractionColor.entries) {
                    ThemedDropdownMenuItem(
                        text = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                            ) {
                                ThemedSurface(
                                    containerColor = Color(color.argb),
                                    shape = LocalLinkpointLook.current.badgeShape,
                                    modifier = Modifier.size(16.dp),
                                ) {}
                                Text(interactionColorLabel(color))
                            }
                        },
                        onClick = {
                            menuExpanded = false
                            onSelect(color)
                        },
                    )
                }
            }
        }
    }
}

internal fun interactionTriggerIcon(type: InteractionTriggerType): ImageVector = when (type) {
    InteractionTriggerType.TOUCH -> LinkpointIcons.Action.TouchInteract
    InteractionTriggerType.PROXIMITY_SENSOR -> LinkpointIcons.World.NearMe
    InteractionTriggerType.COLLISION -> LinkpointIcons.World.TargetCrosshair
    InteractionTriggerType.CHAT_LISTEN -> LinkpointIcons.Comms.Chat
    InteractionTriggerType.TIMER -> LinkpointIcons.Status.HourglassEmpty
    InteractionTriggerType.ON_REZ -> LinkpointIcons.World.Object3d
}

@Composable
internal fun interactionTriggerTitle(type: InteractionTriggerType): String = when (type) {
    InteractionTriggerType.TOUCH -> stringResource(BuildStudioR.string.world_build_studio_interaction_trigger_touch)
    InteractionTriggerType.PROXIMITY_SENSOR -> stringResource(BuildStudioR.string.world_build_studio_interaction_trigger_proximity)
    InteractionTriggerType.COLLISION -> stringResource(BuildStudioR.string.world_build_studio_interaction_trigger_collision)
    InteractionTriggerType.CHAT_LISTEN -> stringResource(BuildStudioR.string.world_build_studio_interaction_trigger_chat_listen)
    InteractionTriggerType.TIMER -> stringResource(BuildStudioR.string.world_build_studio_interaction_trigger_timer)
    InteractionTriggerType.ON_REZ -> stringResource(BuildStudioR.string.world_build_studio_interaction_trigger_on_rez)
}

@Composable
internal fun interactionAccessLabel(access: InteractionAccess): String = when (access) {
    InteractionAccess.EVERYONE -> stringResource(BuildStudioR.string.world_build_studio_interaction_access_everyone)
    InteractionAccess.OWNER_ONLY -> stringResource(BuildStudioR.string.world_build_studio_interaction_access_owner)
    InteractionAccess.GROUP_ONLY -> stringResource(BuildStudioR.string.world_build_studio_interaction_access_group)
}

@Composable
internal fun interactionBlueprintLabel(blueprint: InteractionBlueprint): String = when (blueprint) {
    InteractionBlueprint.LIGHT_SWITCH -> stringResource(BuildStudioR.string.world_build_studio_interaction_blueprint_light_switch)
    InteractionBlueprint.TOUCH_DOOR -> stringResource(BuildStudioR.string.world_build_studio_interaction_blueprint_touch_door)
    InteractionBlueprint.HOVER_TEXT -> stringResource(BuildStudioR.string.world_build_studio_interaction_blueprint_hover_text)
    InteractionBlueprint.ITEM_GIVER -> stringResource(BuildStudioR.string.world_build_studio_interaction_blueprint_item_giver)
    InteractionBlueprint.PROXIMITY_GREETER -> stringResource(BuildStudioR.string.world_build_studio_interaction_blueprint_proximity_greeter)
}

internal fun interactionActionIcon(kind: InteractionActionKind): ImageVector = when (kind) {
    InteractionActionKind.TOGGLE_POINT_LIGHT -> LinkpointIcons.World.LightSource
    InteractionActionKind.TOGGLE_GLOW -> LinkpointIcons.System.EffectsSparkle
    InteractionActionKind.DOOR_MOTION -> LinkpointIcons.World.BuildTools
    InteractionActionKind.CHAT_MESSAGE -> LinkpointIcons.Comms.Chat
    InteractionActionKind.SET_HOVER_TEXT -> LinkpointIcons.System.Typography
    InteractionActionKind.GIVE_INVENTORY_ITEM -> LinkpointIcons.Inventory.Object
    InteractionActionKind.PLAY_SOUND -> LinkpointIcons.Media.VolumeOn
    InteractionActionKind.TRIGGER_PARTICLE_PRESET -> LinkpointIcons.System.EffectsSparkle
}

@Composable
internal fun interactionActionTitle(kind: InteractionActionKind): String = when (kind) {
    InteractionActionKind.TOGGLE_POINT_LIGHT -> stringResource(BuildStudioR.string.world_build_studio_interaction_action_light_title)
    InteractionActionKind.TOGGLE_GLOW -> stringResource(BuildStudioR.string.world_build_studio_interaction_action_glow_title)
    InteractionActionKind.DOOR_MOTION -> stringResource(BuildStudioR.string.world_build_studio_interaction_action_door_title)
    InteractionActionKind.CHAT_MESSAGE -> stringResource(BuildStudioR.string.world_build_studio_interaction_action_chat_title)
    InteractionActionKind.SET_HOVER_TEXT -> stringResource(BuildStudioR.string.world_build_studio_interaction_action_hover_title)
    InteractionActionKind.GIVE_INVENTORY_ITEM -> stringResource(BuildStudioR.string.world_build_studio_interaction_action_give_title)
    InteractionActionKind.PLAY_SOUND -> stringResource(BuildStudioR.string.world_build_studio_interaction_action_sound_title)
    InteractionActionKind.TRIGGER_PARTICLE_PRESET -> stringResource(BuildStudioR.string.world_build_studio_interaction_action_particles_title)
}

@Composable
internal fun interactionColorLabel(color: InteractionColor): String = when (color) {
    InteractionColor.WARM_AMBER -> stringResource(BuildStudioR.string.world_build_studio_interaction_color_warm_amber)
    InteractionColor.COOL_WHITE -> stringResource(BuildStudioR.string.world_build_studio_interaction_color_cool_white)
    InteractionColor.SOFT_CYAN -> stringResource(BuildStudioR.string.world_build_studio_interaction_color_soft_cyan)
    InteractionColor.SUNSET_CORAL -> stringResource(BuildStudioR.string.world_build_studio_interaction_color_sunset_coral)
    InteractionColor.EMERALD -> stringResource(BuildStudioR.string.world_build_studio_interaction_color_emerald)
    InteractionColor.LAVENDER -> stringResource(BuildStudioR.string.world_build_studio_interaction_color_lavender)
}

@Composable
private fun interactionParticlePresetLabel(preset: ParticlePreset): String = when (preset) {
    ParticlePreset.FIRE -> stringResource(BuildStudioR.string.world_build_studio_particles_preset_fire)
    ParticlePreset.SMOKE -> stringResource(BuildStudioR.string.world_build_studio_particles_preset_smoke)
    ParticlePreset.SPARKLES -> stringResource(BuildStudioR.string.world_build_studio_particles_preset_sparkles)
    ParticlePreset.RAIN -> stringResource(BuildStudioR.string.world_build_studio_particles_preset_rain)
    ParticlePreset.FOUNTAIN -> stringResource(BuildStudioR.string.world_build_studio_particles_preset_fountain)
    ParticlePreset.MAGIC_SWIRL -> stringResource(BuildStudioR.string.world_build_studio_particles_preset_magic_swirl)
    ParticlePreset.RIBBON_TRAIL -> stringResource(BuildStudioR.string.world_build_studio_particles_preset_ribbon_trail)
}
