package app.linkpoint.viewer.ui

import android.view.KeyEvent
import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.input.ActionCategory
import app.linkpoint.viewer.input.GamepadButtonCatalog
import app.linkpoint.viewer.input.GamepadButtonSpec
import app.linkpoint.viewer.input.GamepadLiveState
import app.linkpoint.viewer.input.GamepadPreset
import app.linkpoint.viewer.input.InputConfig
import app.linkpoint.viewer.input.KeyChord
import app.linkpoint.viewer.input.LeftStickMode
import app.linkpoint.viewer.input.WorldAction
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.resolveThemedCanvasStrokeWidth
import app.linkpoint.viewer.theme.themedBorderTint
import app.linkpoint.viewer.theme.themedSurfaceTint
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.MovableFocusController
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedRadioRow
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.audioSelectable
import app.linkpoint.viewer.ui.components.movableFocusPreserving
import app.linkpoint.viewer.ui.components.rememberEffectiveLinkpointMotion
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.ui.components.themedInteractiveState
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlin.math.abs
import kotlin.math.roundToInt
import app.linkpoint.feature.settings.R as FeatureSettingsR

/** Concise 1-2 word badge names shown inside physical controller button hotspots. */
object ControllerMappingLabels {
    fun shortActionLabel(action: WorldAction?): String = when (action) {
        null -> "Unbound"
        WorldAction.MOVE_FORWARD -> "Move Fwd"
        WorldAction.MOVE_BACKWARD -> "Move Back"
        WorldAction.TURN_LEFT -> "Turn Left"
        WorldAction.TURN_RIGHT -> "Turn Right"
        WorldAction.STRAFE_LEFT -> "Strafe L"
        WorldAction.STRAFE_RIGHT -> "Strafe R"
        WorldAction.JUMP_FLY_UP -> "Jump / Up"
        WorldAction.CROUCH_FLY_DOWN -> "Crouch / Dn"
        WorldAction.TOGGLE_FLY -> "Toggle Fly"
        WorldAction.TOGGLE_RUN -> "Always Run"
        WorldAction.TOGGLE_MOUSELOOK -> "Mouselook"
        WorldAction.TOGGLE_FLYCAM -> "Flycam"
        WorldAction.RESET_CAMERA -> "Reset Cam"
        WorldAction.ZOOM_IN -> "Zoom In"
        WorldAction.ZOOM_OUT -> "Zoom Out"
        WorldAction.ORBIT_UP -> "Orbit Up"
        WorldAction.ORBIT_DOWN -> "Orbit Down"
        WorldAction.ORBIT_LEFT -> "Orbit Left"
        WorldAction.ORBIT_RIGHT -> "Orbit Right"
        WorldAction.INTERACT_RETICLE -> "Interact"
        WorldAction.PRIMARY_FIRE -> "Fire"
        WorldAction.RELEASE_CONTROLS -> "Release Keys"
        WorldAction.SIT_OR_STAND -> "Sit / Stand"
        WorldAction.SIT_ON_GROUND -> "Ground Sit"
        WorldAction.TOGGLE_VOICE_MUTE -> "Voice Mic"
        WorldAction.FOCUS_CHAT -> "Local Chat"
        WorldAction.TOGGLE_ZEN_HUD -> "Hide HUD"
        WorldAction.OPEN_QUICK_MENU -> "Quick Menu"
        WorldAction.OPEN_ACTION_WHEEL -> "Action Wheel"
        WorldAction.TOGGLE_MASTER_MUTE -> "Mute Audio"
    }

    /** Localized badge label; UI renders this, [shortActionLabel] stays the English form. */
    @StringRes
    fun shortActionLabelRes(action: WorldAction?): Int = when (action) {
        null -> ViewerResourceBridge.stringResByName("settings_controller_mapping_unbound", "Unbound")
        WorldAction.MOVE_FORWARD -> FeatureSettingsR.string.settings_controller_action_short_move_forward
        WorldAction.MOVE_BACKWARD -> FeatureSettingsR.string.settings_controller_action_short_move_backward
        WorldAction.TURN_LEFT -> FeatureSettingsR.string.settings_controller_action_short_turn_left
        WorldAction.TURN_RIGHT -> FeatureSettingsR.string.settings_controller_action_short_turn_right
        WorldAction.STRAFE_LEFT -> FeatureSettingsR.string.settings_controller_action_short_strafe_left
        WorldAction.STRAFE_RIGHT -> FeatureSettingsR.string.settings_controller_action_short_strafe_right
        WorldAction.JUMP_FLY_UP -> FeatureSettingsR.string.settings_controller_action_short_jump_fly_up
        WorldAction.CROUCH_FLY_DOWN -> FeatureSettingsR.string.settings_controller_action_short_crouch_fly_down
        WorldAction.TOGGLE_FLY -> FeatureSettingsR.string.settings_controller_action_short_toggle_fly
        WorldAction.TOGGLE_RUN -> FeatureSettingsR.string.settings_controller_action_short_toggle_run
        WorldAction.TOGGLE_MOUSELOOK -> ViewerResourceBridge.stringResByName("settings_controller_action_short_toggle_mouselook", "Mouselook")
        WorldAction.TOGGLE_FLYCAM -> ViewerResourceBridge.stringResByName("settings_controller_action_short_toggle_flycam", "Flycam")
        WorldAction.RESET_CAMERA -> FeatureSettingsR.string.settings_controller_action_short_reset_camera
        WorldAction.ZOOM_IN -> FeatureSettingsR.string.settings_controller_action_short_zoom_in
        WorldAction.ZOOM_OUT -> FeatureSettingsR.string.settings_controller_action_short_zoom_out
        WorldAction.ORBIT_UP -> FeatureSettingsR.string.settings_controller_action_short_orbit_up
        WorldAction.ORBIT_DOWN -> FeatureSettingsR.string.settings_controller_action_short_orbit_down
        WorldAction.ORBIT_LEFT -> FeatureSettingsR.string.settings_controller_action_short_orbit_left
        WorldAction.ORBIT_RIGHT -> FeatureSettingsR.string.settings_controller_action_short_orbit_right
        WorldAction.INTERACT_RETICLE -> FeatureSettingsR.string.settings_controller_action_short_interact_reticle
        WorldAction.PRIMARY_FIRE -> FeatureSettingsR.string.settings_controller_action_short_primary_fire
        WorldAction.RELEASE_CONTROLS -> FeatureSettingsR.string.settings_controller_action_short_release_controls
        WorldAction.SIT_OR_STAND -> FeatureSettingsR.string.settings_controller_action_short_sit_or_stand
        WorldAction.SIT_ON_GROUND -> FeatureSettingsR.string.settings_controller_action_short_sit_on_ground
        WorldAction.TOGGLE_VOICE_MUTE -> FeatureSettingsR.string.settings_controller_action_short_toggle_voice_mute
        WorldAction.FOCUS_CHAT -> FeatureSettingsR.string.settings_controller_action_short_focus_chat
        WorldAction.TOGGLE_ZEN_HUD -> FeatureSettingsR.string.settings_controller_action_short_toggle_zen_hud
        WorldAction.OPEN_QUICK_MENU -> FeatureSettingsR.string.settings_controller_action_short_open_quick_menu
        WorldAction.OPEN_ACTION_WHEEL -> FeatureSettingsR.string.settings_controller_action_short_open_action_wheel
        WorldAction.TOGGLE_MASTER_MUTE -> FeatureSettingsR.string.settings_controller_action_short_toggle_master_mute
    }

    @StringRes
    fun leftStickSummaryRes(mode: LeftStickMode): Int = when (mode) {
        LeftStickMode.SL_STRAFE -> FeatureSettingsR.string.settings_controller_left_stick_move_strafe
        LeftStickMode.SL_TURN -> FeatureSettingsR.string.settings_controller_left_stick_move_turn
    }

    /** Inverted axis letters for the right-stick summary, or null when neither axis inverts. */
    fun rightStickInvertedAxes(config: InputConfig): String? = buildList {
        if (config.invertLookX) add("X")
        if (config.invertLookY) add("Y")
    }.takeIf { it.isNotEmpty() }?.joinToString(" ")

    fun leftStickSummary(mode: LeftStickMode): String = when (mode) {
        LeftStickMode.SL_STRAFE -> "Move & Strafe"
        LeftStickMode.SL_TURN -> "Move & Turn"
    }

    fun rightStickSummary(config: InputConfig): String = buildString {
        append("Camera Rotate")
        if (config.invertLookY || config.invertLookX) {
            append(" (Inv")
            if (config.invertLookX) append(" X")
            if (config.invertLookY) append(" Y")
            append(")")
        }
    }
}

/** Pure accessibility formatting and reflow helpers for the Visual Controller Mapper. */
object ControllerMappingAccessibility {
    const val CLUSTER_STACK_BREAKPOINT_DP: Float = 420f

    fun shouldStackControllerClusters(
        maxWidthDp: Float,
        isCompactHeight: Boolean = false,
    ): Boolean = isCompactHeight || maxWidthDp < CLUSTER_STACK_BREAKPOINT_DP

    /** Quantizes a normalized trigger pull in [0, 1] to 10% steps to avoid TalkBack drift spam. */
    fun quantizePercent10(value: Float): Int {
        if (!value.isFinite()) return 0
        val clamped = value.coerceIn(0f, 1f)
        return ((clamped * 10f).roundToInt() * 10).coerceIn(0, 100)
    }

    /** Quantizes a signed stick axis in [-1, 1] to 10% steps to avoid TalkBack drift spam. */
    fun quantizeSignedPercent10(value: Float): Int {
        if (!value.isFinite()) return 0
        val clamped = value.coerceIn(-1f, 1f)
        return ((clamped * 10f).roundToInt() * 10).coerceIn(-100, 100)
    }

    fun hotspotVisibleLabel(
        spec: GamepadButtonSpec,
        boundAction: WorldAction?,
        localizedShortAction: String = ControllerMappingLabels.shortActionLabel(boundAction),
    ): String = "${spec.shortGlyph} $localizedShortAction"

    fun hotspotContentDescription(
        spec: GamepadButtonSpec,
        boundAction: WorldAction?,
        localizedFullName: String = spec.fullName,
        localizedShortAction: String = ControllerMappingLabels.shortActionLabel(boundAction),
        localizedFullAction: String? = boundAction?.label,
    ): String {
        val shortAction = localizedShortAction
        val visibleLabel = "${spec.shortGlyph} $shortAction"
        val fullAction = localizedFullAction
        val details = buildList {
            if (!localizedFullName.equals(spec.shortGlyph, ignoreCase = true)) {
                add(localizedFullName)
            }
            if (fullAction != null && !fullAction.equals(shortAction, ignoreCase = true)) {
                add(fullAction)
            }
        }
        return if (details.isEmpty()) visibleLabel else "$visibleLabel, ${details.joinToString(", ")}"
    }

    fun hotspotStateDescription(
        pressed: Boolean,
        selected: Boolean,
        isBound: Boolean,
        analogPull: Float = 0f,
        localizedSelected: String = "Selected",
        localizedPressed: String = "Pressed",
        localizedPulled: String? = null,
        localizedBound: String = "Bound",
        localizedUnbound: String = "Unbound",
        localizedPulledFormat: (Int) -> String = { percent -> "Pulled $percent%" },
    ): String = buildList {
        if (selected) add(localizedSelected)
        if (pressed) add(localizedPressed)
        val pullPercent = quantizePercent10(analogPull)
        if (pullPercent > 0) add(localizedPulled ?: localizedPulledFormat(pullPercent))
        add(if (isBound) localizedBound else localizedUnbound)
    }.joinToString(", ")

    fun pickerChipContentDescription(
        spec: GamepadButtonSpec,
        owner: WorldAction?,
        localizedFullName: String = spec.fullName,
        localizedCurrentlyOwner: String? = owner?.let { "(currently ${it.label})" },
    ): String {
        val prefix = if (localizedFullName.equals(spec.shortGlyph, ignoreCase = true)) {
            spec.shortGlyph
        } else {
            "${spec.shortGlyph}, $localizedFullName"
        }
        return if (owner != null && localizedCurrentlyOwner != null) {
            "$prefix $localizedCurrentlyOwner"
        } else {
            prefix
        }
    }

    fun analogStickContentDescription(
        stickTitle: String,
        roleLabel: String,
        axisX: Float,
        axisY: Float,
        localizedCentered: String = "centered",
        localizedDeflection: String? = null,
    ): String {
        val qx = quantizeSignedPercent10(axisX)
        val qy = quantizeSignedPercent10(axisY)
        if (qx == 0 && qy == 0) {
            return "$stickTitle, $roleLabel, $localizedCentered"
        }
        val deflection = localizedDeflection ?: buildList {
            if (qx < 0) {
                add("left ${-qx}%")
            } else if (qx > 0) {
                add("right $qx%")
            }
            if (qy < 0) {
                add("up ${-qy}%")
            } else if (qy > 0) {
                add("down $qy%")
            }
        }.joinToString(", ")
        return "$stickTitle, $roleLabel, $deflection"
    }

    fun buildAnalogStickCanvasSemantics(
        stickTitle: String,
        roleLabel: String,
        axisX: Float,
        axisY: Float,
        localizedCentered: String = "centered",
        localizedDeflection: String? = null,
    ): SemanticsPropertyReceiver.() -> Unit {
        val description = analogStickContentDescription(
            stickTitle,
            roleLabel,
            axisX,
            axisY,
            localizedCentered,
            localizedDeflection,
        )
        return {
            role = Role.Image
            contentDescription = description
        }
    }
}

/**
 * Interactive visual mapping interface for binding physical game controller buttons to
 * Second Life in-world actions (jump/fly, camera rotation, movement, zoom, interact, etc.).
 */
@Composable
fun VisualGameControllerPanel(
    config: InputConfig,
    connectedGamepads: List<String>,
    liveState: GamepadLiveState,
    selectedButtonCode: Int?,
    onSelectButton: (Int) -> Unit,
    onApplyPreset: (GamepadPreset) -> Unit,
    onChangeLeftStickMode: (LeftStickMode) -> Unit,
    onClearAllGamepad: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val windowLayoutClass = LocalWindowLayoutClass.current
    val performHaptic = rememberHapticPerformer()
    val activePreset = remember(config) { config.matchingGamepadPreset() }

    val subtitleText = when {
        connectedGamepads.isNotEmpty() -> stringResource(
            FeatureSettingsR.string.settings_controller_mapping_subtitle_connected,
            connectedGamepads.joinToString(", "),
        )

        !config.gamepadEnabled ->
            stringResource(FeatureSettingsR.string.settings_controller_mapping_subtitle_disabled)

        else ->
            stringResource(FeatureSettingsR.string.settings_controller_mapping_subtitle_tap)
    }

    ThemedToolPanel(
        title = stringResource(FeatureSettingsR.string.settings_controller_mapping_panel_title),
        subtitle = subtitleText,
        accentColor = cs.secondary,
        widthPolicy = PanelContentWidthPolicy.FULL_WORKSPACE,
        modifier = modifier.testTag("visual_controller_panel"),
    ) {
        // Preset strip matching Second Life control layouts
        ThemedFlowActionRow(
            modifier = Modifier.selectableGroup(),
        ) {
            for (preset in GamepadPreset.entries) {
                val isSelected = activePreset == preset
                ThemedChip(
                    selected = isSelected,
                    onClick = {
                        performHaptic(HapticEffect.SELECTION_TICK)
                        onApplyPreset(preset)
                    },
                    leadingIcon = if (isSelected) {
                        { Icon(LinkpointIcons.Status.Confirm, contentDescription = null, modifier = Modifier.size(16.dp)) }
                    } else {
                        null
                    },
                    label = { Text(stringResource(preset.labelRes)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("gamepad_preset_${preset.name.lowercase()}"),
                )
            }
            ThemedButton(
                onClick = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    onClearAllGamepad()
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("gamepad_clear_all_button"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Icon(LinkpointIcons.Action.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                Text(stringResource(FeatureSettingsR.string.settings_controller_mapping_dia_clear_pad))
            }
        }

        Text(
            text = activePreset?.let { stringResource(it.summaryRes) }
                ?: stringResource(FeatureSettingsR.string.settings_controller_mapping_custom_summary),
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
        )

        // Interactive physical controller diagram
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("visual_controller_diagram"),
        ) {
            val isWide = windowLayoutClass.supportsWideDiagramForContainer(maxWidth)
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                // Shoulder Triggers & Bumpers (LT, LB ... RB, RT)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ShoulderButtonHotspot(
                        spec = GamepadButtonCatalog.byKeyCode(KeyEvent.KEYCODE_BUTTON_L2)!!,
                        boundAction = config.actionForGamepadButton(KeyEvent.KEYCODE_BUTTON_L2),
                        pressed = KeyEvent.KEYCODE_BUTTON_L2 in liveState.pressedButtons,
                        selected = selectedButtonCode == KeyEvent.KEYCODE_BUTTON_L2,
                        analogPull = liveState.leftTrigger,
                        onClick = { onSelectButton(KeyEvent.KEYCODE_BUTTON_L2) },
                        modifier = Modifier.weight(1f),
                    )
                    ShoulderButtonHotspot(
                        spec = GamepadButtonCatalog.byKeyCode(KeyEvent.KEYCODE_BUTTON_L1)!!,
                        boundAction = config.actionForGamepadButton(KeyEvent.KEYCODE_BUTTON_L1),
                        pressed = KeyEvent.KEYCODE_BUTTON_L1 in liveState.pressedButtons,
                        selected = selectedButtonCode == KeyEvent.KEYCODE_BUTTON_L1,
                        analogPull = 0f,
                        onClick = { onSelectButton(KeyEvent.KEYCODE_BUTTON_L1) },
                        modifier = Modifier.weight(1f),
                    )
                    ShoulderButtonHotspot(
                        spec = GamepadButtonCatalog.byKeyCode(KeyEvent.KEYCODE_BUTTON_R1)!!,
                        boundAction = config.actionForGamepadButton(KeyEvent.KEYCODE_BUTTON_R1),
                        pressed = KeyEvent.KEYCODE_BUTTON_R1 in liveState.pressedButtons,
                        selected = selectedButtonCode == KeyEvent.KEYCODE_BUTTON_R1,
                        analogPull = 0f,
                        onClick = { onSelectButton(KeyEvent.KEYCODE_BUTTON_R1) },
                        modifier = Modifier.weight(1f),
                    )
                    ShoulderButtonHotspot(
                        spec = GamepadButtonCatalog.byKeyCode(KeyEvent.KEYCODE_BUTTON_R2)!!,
                        boundAction = config.actionForGamepadButton(KeyEvent.KEYCODE_BUTTON_R2),
                        pressed = KeyEvent.KEYCODE_BUTTON_R2 in liveState.pressedButtons,
                        selected = selectedButtonCode == KeyEvent.KEYCODE_BUTTON_R2,
                        analogPull = liveState.rightTrigger,
                        onClick = { onSelectButton(KeyEvent.KEYCODE_BUTTON_R2) },
                        modifier = Modifier.weight(1f),
                    )
                }

                // Contoured Controller Deck holding D-Pad, Analog Sticks, Center buttons, and Face Diamond
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(LocalLinkpointLook.current.cardShape)
                        .background(cs.surfaceContainerLow)
                        .themedBorder(shape = LocalLinkpointLook.current.cardShape),
                ) {
                    ControllerSilhouetteBackdrop(
                        modifier = Modifier
                            .matchParentSize()
                            .padding(LocalLinkpointDensity.current.menuItemVerticalPadding),
                    )

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = if (isWide) LocalLinkpointDensity.current.sectionSpacing else LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemHorizontalPadding),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        // Top Deck: D-Pad (Left) · Select/Start (Center) · Face A/B/X/Y Diamond (Right)
                        val currentConfig by rememberUpdatedState(config)
                        val currentLiveState by rememberUpdatedState(liveState)
                        val currentSelectedButtonCode by rememberUpdatedState(selectedButtonCode)
                        val currentOnSelectButton by rememberUpdatedState(onSelectButton)
                        val dpadFocusController = remember { MovableFocusController(null) }
                        val centerMenuFocusController = remember { MovableFocusController(null) }
                        val faceDiamondFocusController = remember { MovableFocusController(null) }
                        val movableDpadCluster = remember(dpadFocusController) {
                            movableContentOf<Modifier> { clusterModifier ->
                                DpadCluster(
                                    config = currentConfig,
                                    liveState = currentLiveState,
                                    selectedButtonCode = currentSelectedButtonCode,
                                    onSelectButton = currentOnSelectButton,
                                    modifier = clusterModifier.movableFocusPreserving(dpadFocusController),
                                )
                            }
                        }
                        val movableCenterMenuCluster = remember(centerMenuFocusController) {
                            movableContentOf<Modifier> { clusterModifier ->
                                CenterMenuCluster(
                                    config = currentConfig,
                                    liveState = currentLiveState,
                                    selectedButtonCode = currentSelectedButtonCode,
                                    onSelectButton = currentOnSelectButton,
                                    modifier = clusterModifier.movableFocusPreserving(centerMenuFocusController),
                                )
                            }
                        }
                        val movableFaceDiamondCluster = remember(faceDiamondFocusController) {
                            movableContentOf<Modifier> { clusterModifier ->
                                FaceDiamondCluster(
                                    config = currentConfig,
                                    liveState = currentLiveState,
                                    selectedButtonCode = currentSelectedButtonCode,
                                    onSelectButton = currentOnSelectButton,
                                    modifier = clusterModifier.movableFocusPreserving(faceDiamondFocusController),
                                )
                            }
                        }
                        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                            val shouldStack = ControllerMappingAccessibility.shouldStackControllerClusters(
                                maxWidthDp = maxWidth.value,
                                isCompactHeight = windowLayoutClass.isCompactHeight,
                            )
                            dpadFocusController.onTransitionKey(shouldStack)
                            centerMenuFocusController.onTransitionKey(shouldStack)
                            faceDiamondFocusController.onTransitionKey(shouldStack)
                            if (shouldStack) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                ) {
                                    movableDpadCluster(Modifier.fillMaxWidth())
                                    movableCenterMenuCluster(Modifier.fillMaxWidth())
                                    movableFaceDiamondCluster(Modifier.fillMaxWidth())
                                }
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    movableDpadCluster(Modifier.weight(1f))
                                    movableCenterMenuCluster(Modifier.padding(horizontal = LocalLinkpointDensity.current.microSpacing))
                                    movableFaceDiamondCluster(Modifier.weight(1f))
                                }
                            }
                        }

                        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

                        // Lower Deck: Twin Analog Sticks + L3/R3 Click Hotspots
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AnalogStickCard(
                                stickTitle = stringResource(FeatureSettingsR.string.settings_controller_left_stick),
                                roleLabel = stringResource(ControllerMappingLabels.leftStickSummaryRes(config.leftStickMode)),
                                axisX = liveState.leftStickX,
                                axisY = liveState.leftStickY,
                                clickSpec = GamepadButtonCatalog.byKeyCode(KeyEvent.KEYCODE_BUTTON_THUMBL)!!,
                                boundClickAction = config.actionForGamepadButton(KeyEvent.KEYCODE_BUTTON_THUMBL),
                                clickPressed = KeyEvent.KEYCODE_BUTTON_THUMBL in liveState.pressedButtons,
                                clickSelected = selectedButtonCode == KeyEvent.KEYCODE_BUTTON_THUMBL,
                                onClickStickButton = { onSelectButton(KeyEvent.KEYCODE_BUTTON_THUMBL) },
                                modifier = Modifier.weight(1f),
                            )

                            AnalogStickCard(
                                stickTitle = stringResource(FeatureSettingsR.string.settings_controller_right_stick),
                                roleLabel = ControllerMappingLabels.rightStickInvertedAxes(config)?.let { axes ->
                                    stringResource(
                                        FeatureSettingsR.string.settings_controller_right_stick_camera_rotate_inverted,
                                        axes,
                                    )
                                } ?: stringResource(FeatureSettingsR.string.settings_controller_right_stick_camera_rotate),
                                axisX = liveState.rightStickX,
                                axisY = liveState.rightStickY,
                                clickSpec = GamepadButtonCatalog.byKeyCode(KeyEvent.KEYCODE_BUTTON_THUMBR)!!,
                                boundClickAction = config.actionForGamepadButton(KeyEvent.KEYCODE_BUTTON_THUMBR),
                                clickPressed = KeyEvent.KEYCODE_BUTTON_THUMBR in liveState.pressedButtons,
                                clickSelected = selectedButtonCode == KeyEvent.KEYCODE_BUTTON_THUMBR,
                                onClickStickButton = { onSelectButton(KeyEvent.KEYCODE_BUTTON_THUMBR) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }

        // Left Stick horizontal axis SL mode toggle (Strafe vs Turn)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            Text(
                text = stringResource(FeatureSettingsR.string.settings_controller_mapping_dia_left_stick_horizontal_axis),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurface,
            )
            for (mode in LeftStickMode.entries) {
                ThemedRadioRow(
                    title = stringResource(mode.labelRes),
                    summary = stringResource(mode.summaryRes),
                    selected = config.leftStickMode == mode,
                    onClick = { onChangeLeftStickMode(mode) },
                    modifier = Modifier.testTag("left_stick_mode_${mode.name.lowercase()}"),
                )
            }
        }

        // Live hardware feedback line when physical controller buttons are pressed
        val lastCode = liveState.lastButtonCode
        if (lastCode != null || liveState.pressedButtons.isNotEmpty()) {
            val activeNames = liveState.pressedButtons.map { KeyChord.gamepadButtonLabel(it) }
            val statusLine = if (activeNames.isNotEmpty()) {
                val action = config.actionForGamepadButton(liveState.pressedButtons.first())
                if (action != null) {
                    stringResource(
                        FeatureSettingsR.string.settings_controller_mapping_pressed_action,
                        activeNames.joinToString(" + "),
                        LocaleFormatters.directionalArrow(),
                        stringResource(action.labelRes),
                    )
                } else {
                    stringResource(
                        FeatureSettingsR.string.settings_controller_mapping_pressed_unbound,
                        activeNames.joinToString(" + "),
                    )
                }
            } else {
                stringResource(
                    FeatureSettingsR.string.settings_controller_mapping_last_pressed,
                    KeyChord.gamepadButtonLabel(lastCode ?: 0),
                )
            }
            ThemedInlineStatusBanner(
                message = statusLine,
                tone = StatusBadgeTone.NEUTRAL,
                icon = LinkpointIcons.System.Gamepad,
                textStyle = MaterialTheme.typography.labelMedium,
                liveRegionMode = LiveRegionMode.Polite,
            )
        }
    }
}

@Composable
private fun ControllerSilhouetteBackdrop(modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val contour = cs.themedBorderTint(
        color = look.wireframeInactiveBorderColor(cs),
        alpha = 0.25f,
    )
    val bridge = cs.themedSurfaceTint(
        tint = cs.surfaceContainerHighest,
        alpha = 0.35f,
    )
    val outlineStrokeWidth = resolveThemedCanvasStrokeWidth(look, 2.dp)
    val centerGuideWidth = resolveThemedCanvasStrokeWidth(look, 1.dp)
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        // Soft symmetrical twin-grip silhouette behind interactive button clusters
        val bodyPath = Path().apply {
            moveTo(w * 0.14f, h * 0.08f)
            lineTo(w * 0.86f, h * 0.08f)
            cubicTo(w * 0.96f, h * 0.08f, w * 0.99f, h * 0.42f, w * 0.94f, h * 0.88f)
            cubicTo(w * 0.90f, h * 0.98f, w * 0.76f, h * 0.96f, w * 0.68f, h * 0.80f)
            lineTo(w * 0.32f, h * 0.80f)
            cubicTo(w * 0.24f, h * 0.96f, w * 0.10f, h * 0.98f, w * 0.06f, h * 0.88f)
            cubicTo(w * 0.01f, h * 0.42f, w * 0.04f, h * 0.08f, w * 0.14f, h * 0.08f)
            close()
        }
        drawPath(path = bodyPath, color = bridge)
        drawPath(
            path = bodyPath,
            color = contour,
            style = Stroke(width = outlineStrokeWidth.toPx(), cap = StrokeCap.Round),
        )

        // Subtle center guide line separating left/right grip zones
        drawRect(
            color = contour,
            topLeft = Offset(w * 0.495f, h * 0.12f),
            size = Size(width = centerGuideWidth.toPx(), height = h * 0.62f),
        )
    }
}

@Composable
private fun ShoulderButtonHotspot(
    spec: GamepadButtonSpec,
    boundAction: WorldAction?,
    pressed: Boolean,
    selected: Boolean,
    analogPull: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val boundLabel = stringResource(ControllerMappingLabels.shortActionLabelRes(boundAction))
    val localizedStatePulled = ControllerMappingAccessibility.quantizePercent10(analogPull)
        .takeIf { it > 0 }
        ?.let { stringResource(FeatureSettingsR.string.settings_controller_mapping_state_pulled, it) }
    val isBound = boundAction != null

    val targetContainer = when {
        pressed -> cs.primary
        selected -> cs.secondaryContainer
        isBound -> cs.surfaceContainerHighest
        else -> cs.surfaceContainer
    }
    val motion = rememberEffectiveLinkpointMotion()
    val animatedContainer by animateColorAsState(
        targetValue = targetContainer,
        animationSpec = motion.pressSpec(),
        label = "shoulder_bg",
    )
    val container = if (motion.isMotionCollapsed) targetContainer else animatedContainer
    val contentColor = when {
        pressed -> cs.onPrimary
        selected -> cs.onSecondaryContainer
        isBound -> cs.onSurface
        else -> cs.onSurfaceVariant
    }
    val borderColor = when {
        pressed -> cs.primary
        selected -> cs.secondary
        isBound -> cs.primary
        else -> cs.outlineVariant
    }

    val localizedFullName = stringResource(spec.fullNameRes)
    val localizedShortAction = stringResource(ControllerMappingLabels.shortActionLabelRes(boundAction))
    val localizedFullAction = boundAction?.let { stringResource(it.labelRes) }
    val mapActionLabel = viewerStringResource("settings_controller_map_button_action", "Map %1\$s", localizedFullName)
    val localizedStateSelected = viewerStringResource("settings_language_selected_cd", "Selected")
    val localizedStatePressed = viewerStringResource("settings_controller_mapping_state_pressed", "Pressed")
    val localizedStateBound = viewerStringResource("settings_controls_binding_bound", "Bound")
    val localizedStateUnbound = viewerStringResource("settings_controller_mapping_unbound", "Unbound")

    val cardShape = LocalLinkpointLook.current.cardShape
    val hotspotInteractionSource = remember { MutableInteractionSource() }
    ThemedSurface(
        modifier = modifier
            .defaultMinSize(minHeight = 52.dp)
            .clip(cardShape)
            .themedInteractiveState(
                interactionSource = hotspotInteractionSource,
                shape = cardShape,
            )
            .audioSelectable(
                selected = selected,
                interactionSource = hotspotInteractionSource,
                indication = LocalIndication.current,
                role = Role.Button,
                onClickLabel = mapActionLabel,
                hapticEffect = HapticEffect.CHIP_TAP,
                onClick = onClick,
            )
            .semantics(mergeDescendants = true) {
                contentDescription = ControllerMappingAccessibility.hotspotContentDescription(
                    spec,
                    boundAction,
                    localizedFullName,
                    localizedShortAction,
                    localizedFullAction,
                )
                stateDescription = ControllerMappingAccessibility.hotspotStateDescription(
                    pressed = pressed,
                    selected = selected,
                    isBound = isBound,
                    analogPull = analogPull,
                    localizedSelected = localizedStateSelected,
                    localizedPressed = localizedStatePressed,
                    localizedPulled = localizedStatePulled,
                    localizedBound = localizedStateBound,
                    localizedUnbound = localizedStateUnbound,
                )
            }
            .testTag("pad_hotspot_${spec.keyCode}"),
        containerColor = container,
        border = LocalLinkpointLook.current.let { look ->
            look.borderStroke(
                color = borderColor,
                width = if (selected || pressed) look.emphasisBorderWidth(2.dp) else look.controlBorderWidth,
            )
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Box(modifier = Modifier.fillMaxWidth()) {
            if (analogPull > 0.02f) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .padding(bottom = 1.dp),
                    contentAlignment = Alignment.BottomStart,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(analogPull.coerceIn(0f, 1f))
                            .height(4.dp)
                            .background(contentCs.primary),
                    )
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(LocalLinkpointDensity.current.compactSpacing)
                    .clearAndSetSemantics {},
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                Text(
                    text = spec.shortGlyph,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = if (pressed) contentCs.onPrimary else contentCs.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = boundLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = contentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun DpadCluster(
    config: InputConfig,
    liveState: GamepadLiveState,
    selectedButtonCode: Int?,
    onSelectButton: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
    ) {
        Text(
            text = viewerStringResource("settings_controller_mapping_dia_d_pad", "D-PAD"),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            letterSpacing = 0.8.sp,
        )
        PadNodeButton(
            spec = GamepadButtonCatalog.byKeyCode(KeyEvent.KEYCODE_DPAD_UP)!!,
            boundAction = config.actionForGamepadButton(KeyEvent.KEYCODE_DPAD_UP),
            pressed = KeyEvent.KEYCODE_DPAD_UP in liveState.pressedButtons,
            selected = selectedButtonCode == KeyEvent.KEYCODE_DPAD_UP,
            onClick = { onSelectButton(KeyEvent.KEYCODE_DPAD_UP) },
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PadNodeButton(
                spec = GamepadButtonCatalog.byKeyCode(KeyEvent.KEYCODE_DPAD_LEFT)!!,
                boundAction = config.actionForGamepadButton(KeyEvent.KEYCODE_DPAD_LEFT),
                pressed = KeyEvent.KEYCODE_DPAD_LEFT in liveState.pressedButtons,
                selected = selectedButtonCode == KeyEvent.KEYCODE_DPAD_LEFT,
                onClick = { onSelectButton(KeyEvent.KEYCODE_DPAD_LEFT) },
            )
            PadNodeButton(
                spec = GamepadButtonCatalog.byKeyCode(KeyEvent.KEYCODE_DPAD_RIGHT)!!,
                boundAction = config.actionForGamepadButton(KeyEvent.KEYCODE_DPAD_RIGHT),
                pressed = KeyEvent.KEYCODE_DPAD_RIGHT in liveState.pressedButtons,
                selected = selectedButtonCode == KeyEvent.KEYCODE_DPAD_RIGHT,
                onClick = { onSelectButton(KeyEvent.KEYCODE_DPAD_RIGHT) },
            )
        }
        PadNodeButton(
            spec = GamepadButtonCatalog.byKeyCode(KeyEvent.KEYCODE_DPAD_DOWN)!!,
            boundAction = config.actionForGamepadButton(KeyEvent.KEYCODE_DPAD_DOWN),
            pressed = KeyEvent.KEYCODE_DPAD_DOWN in liveState.pressedButtons,
            selected = selectedButtonCode == KeyEvent.KEYCODE_DPAD_DOWN,
            onClick = { onSelectButton(KeyEvent.KEYCODE_DPAD_DOWN) },
        )
    }
}

@Composable
private fun FaceDiamondCluster(
    config: InputConfig,
    liveState: GamepadLiveState,
    selectedButtonCode: Int?,
    onSelectButton: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
    ) {
        Text(
            text = viewerStringResource("settings_controller_mapping_dia_actions", "ACTIONS"),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            letterSpacing = 0.8.sp,
        )
        PadNodeButton(
            spec = GamepadButtonCatalog.byKeyCode(KeyEvent.KEYCODE_BUTTON_Y)!!,
            boundAction = config.actionForGamepadButton(KeyEvent.KEYCODE_BUTTON_Y),
            pressed = KeyEvent.KEYCODE_BUTTON_Y in liveState.pressedButtons,
            selected = selectedButtonCode == KeyEvent.KEYCODE_BUTTON_Y,
            onClick = { onSelectButton(KeyEvent.KEYCODE_BUTTON_Y) },
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PadNodeButton(
                spec = GamepadButtonCatalog.byKeyCode(KeyEvent.KEYCODE_BUTTON_X)!!,
                boundAction = config.actionForGamepadButton(KeyEvent.KEYCODE_BUTTON_X),
                pressed = KeyEvent.KEYCODE_BUTTON_X in liveState.pressedButtons,
                selected = selectedButtonCode == KeyEvent.KEYCODE_BUTTON_X,
                onClick = { onSelectButton(KeyEvent.KEYCODE_BUTTON_X) },
            )
            PadNodeButton(
                spec = GamepadButtonCatalog.byKeyCode(KeyEvent.KEYCODE_BUTTON_B)!!,
                boundAction = config.actionForGamepadButton(KeyEvent.KEYCODE_BUTTON_B),
                pressed = KeyEvent.KEYCODE_BUTTON_B in liveState.pressedButtons,
                selected = selectedButtonCode == KeyEvent.KEYCODE_BUTTON_B,
                onClick = { onSelectButton(KeyEvent.KEYCODE_BUTTON_B) },
            )
        }
        PadNodeButton(
            spec = GamepadButtonCatalog.byKeyCode(KeyEvent.KEYCODE_BUTTON_A)!!,
            boundAction = config.actionForGamepadButton(KeyEvent.KEYCODE_BUTTON_A),
            pressed = KeyEvent.KEYCODE_BUTTON_A in liveState.pressedButtons,
            selected = selectedButtonCode == KeyEvent.KEYCODE_BUTTON_A,
            onClick = { onSelectButton(KeyEvent.KEYCODE_BUTTON_A) },
        )
    }
}

@Composable
private fun CenterMenuCluster(
    config: InputConfig,
    liveState: GamepadLiveState,
    selectedButtonCode: Int?,
    onSelectButton: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        PadNodeButton(
            spec = GamepadButtonCatalog.byKeyCode(KeyEvent.KEYCODE_BUTTON_SELECT)!!,
            boundAction = config.actionForGamepadButton(KeyEvent.KEYCODE_BUTTON_SELECT),
            pressed = KeyEvent.KEYCODE_BUTTON_SELECT in liveState.pressedButtons,
            selected = selectedButtonCode == KeyEvent.KEYCODE_BUTTON_SELECT,
            onClick = { onSelectButton(KeyEvent.KEYCODE_BUTTON_SELECT) },
        )
        PadNodeButton(
            spec = GamepadButtonCatalog.byKeyCode(KeyEvent.KEYCODE_BUTTON_START)!!,
            boundAction = config.actionForGamepadButton(KeyEvent.KEYCODE_BUTTON_START),
            pressed = KeyEvent.KEYCODE_BUTTON_START in liveState.pressedButtons,
            selected = selectedButtonCode == KeyEvent.KEYCODE_BUTTON_START,
            onClick = { onSelectButton(KeyEvent.KEYCODE_BUTTON_START) },
        )
    }
}

@Composable
private fun PadNodeButton(
    spec: GamepadButtonSpec,
    boundAction: WorldAction?,
    pressed: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val isBound = boundAction != null
    val shortAction = stringResource(ControllerMappingLabels.shortActionLabelRes(boundAction))

    val motion = rememberEffectiveLinkpointMotion()
    val targetBgColor = when {
        pressed -> cs.primary
        selected -> cs.secondaryContainer
        isBound -> cs.surfaceContainerHighest
        else -> cs.surface
    }
    val animatedBgColor by animateColorAsState(
        targetValue = targetBgColor,
        animationSpec = motion.pressSpec(),
        label = "pad_node_bg_${spec.keyCode}",
    )
    val bgColor = if (motion.isMotionCollapsed) targetBgColor else animatedBgColor
    val glyphColor = when {
        pressed -> cs.onPrimary
        selected -> cs.onSecondaryContainer
        isBound -> cs.primary
        else -> cs.onSurfaceVariant
    }
    val subColor = when {
        pressed -> cs.onPrimary
        selected -> cs.onSecondaryContainer
        isBound -> cs.onSurface
        else -> cs.onSurfaceVariant
    }
    val borderColor = when {
        pressed -> cs.primary
        selected -> cs.secondary
        isBound -> cs.primary
        else -> cs.outlineVariant
    }

    val localizedFullName = stringResource(spec.fullNameRes)
    val localizedShortAction = stringResource(ControllerMappingLabels.shortActionLabelRes(boundAction))
    val localizedFullAction = boundAction?.let { stringResource(it.labelRes) }
    val mapActionLabel = viewerStringResource("settings_controller_map_button_action", "Map %1\$s", localizedFullName)
    val localizedStateSelected = viewerStringResource("settings_language_selected_cd", "Selected")
    val localizedStatePressed = viewerStringResource("settings_controller_mapping_state_pressed", "Pressed")
    val localizedStateBound = viewerStringResource("settings_controls_binding_bound", "Bound")
    val localizedStateUnbound = viewerStringResource("settings_controller_mapping_unbound", "Unbound")

    val cardShape = LocalLinkpointLook.current.cardShape
    val chipInteractionSource = remember { MutableInteractionSource() }
    ThemedSurface(
        modifier = modifier
            .defaultMinSize(minWidth = 56.dp, minHeight = 48.dp)
            .clip(cardShape)
            .themedInteractiveState(
                interactionSource = chipInteractionSource,
                shape = cardShape,
            )
            .audioSelectable(
                selected = selected,
                interactionSource = chipInteractionSource,
                indication = LocalIndication.current,
                role = Role.Button,
                onClickLabel = mapActionLabel,
                hapticEffect = HapticEffect.CHIP_TAP,
                onClick = onClick,
            )
            .semantics(mergeDescendants = true) {
                contentDescription = ControllerMappingAccessibility.hotspotContentDescription(
                    spec,
                    boundAction,
                    localizedFullName,
                    localizedShortAction,
                    localizedFullAction,
                )
                stateDescription = ControllerMappingAccessibility.hotspotStateDescription(
                    pressed = pressed,
                    selected = selected,
                    isBound = isBound,
                    localizedSelected = localizedStateSelected,
                    localizedPressed = localizedStatePressed,
                    localizedBound = localizedStateBound,
                    localizedUnbound = localizedStateUnbound,
                )
            }
            .testTag("pad_hotspot_${spec.keyCode}"),
        containerColor = bgColor,
        border = LocalLinkpointLook.current.let { look ->
            look.borderStroke(
                color = borderColor,
                width = if (selected || pressed) look.emphasisBorderWidth(2.dp) else look.controlBorderWidth,
            )
        },
    ) {
        Column(
            modifier = Modifier
                .padding(
                    horizontal = LocalLinkpointDensity.current.compactSpacing,
                    vertical = LocalLinkpointDensity.current.microSpacing,
                )
                .clearAndSetSemantics {},
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = spec.shortGlyph,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = glyphColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = shortAction,
                style = MaterialTheme.typography.labelSmall,
                color = subColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun AnalogStickCard(
    stickTitle: String,
    roleLabel: String,
    axisX: Float,
    axisY: Float,
    clickSpec: GamepadButtonSpec,
    boundClickAction: WorldAction?,
    clickPressed: Boolean,
    clickSelected: Boolean,
    onClickStickButton: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val motion = rememberEffectiveLinkpointMotion()
    val clampedX = axisX.coerceIn(-1f, 1f)
    val clampedY = axisY.coerceIn(-1f, 1f)
    val animatedX by animateFloatAsState(
        targetValue = clampedX,
        animationSpec = motion.pressSpec(),
        label = "sx",
    )
    val animatedY by animateFloatAsState(
        targetValue = clampedY,
        animationSpec = motion.pressSpec(),
        label = "sy",
    )
    val animX = if (motion.isMotionCollapsed) clampedX else animatedX
    val animY = if (motion.isMotionCollapsed) clampedY else animatedY
    val stickActive = abs(axisX) > 0.04f || abs(axisY) > 0.04f

    ThemedSurface(
        modifier = modifier,
        containerColor = cs.surfaceContainer,
        borderColor = if (stickActive) cs.primary else null,
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val quantizedX = ControllerMappingAccessibility.quantizeSignedPercent10(axisX)
            val quantizedY = ControllerMappingAccessibility.quantizeSignedPercent10(axisY)
            val localizedCentered = stringResource(FeatureSettingsR.string.settings_controller_stick_centered)
            val localizedDeflection = buildList {
                if (quantizedX < 0) {
                    add(stringResource(FeatureSettingsR.string.settings_controller_stick_deflection_left, -quantizedX))
                } else if (quantizedX > 0) {
                    add(stringResource(FeatureSettingsR.string.settings_controller_stick_deflection_right, quantizedX))
                }
                if (quantizedY < 0) {
                    add(stringResource(FeatureSettingsR.string.settings_controller_stick_deflection_up, -quantizedY))
                } else if (quantizedY > 0) {
                    add(stringResource(FeatureSettingsR.string.settings_controller_stick_deflection_down, quantizedY))
                }
            }.takeIf { it.isNotEmpty() }?.joinToString(", ")
            val look = LocalLinkpointLook.current
            val localDensity = LocalDensity.current
            val socketBg = contentCs.surfaceContainerHighest
            val ringStrokeColor = if (stickActive) {
                contentCs.primary
            } else {
                look.resolveInteractiveBorderColor(
                    color = look.wireframeInactiveBorderColor(contentCs),
                    containerColor = socketBg,
                    clampOpaque = true,
                )
            }
            val ringStrokeWidth = resolveThemedCanvasStrokeWidth(
                look = look,
                baseWidth = 1.5.dp,
            )
            val ringStroke = remember(localDensity, ringStrokeWidth) {
                with(localDensity) { Stroke(width = ringStrokeWidth.toPx()) }
            }
            val puckColor = if (stickActive || clickPressed) contentCs.primary else contentCs.secondary
            Canvas(
                modifier = Modifier
                    .size(44.dp)
                    .semantics(
                        properties = ControllerMappingAccessibility.buildAnalogStickCanvasSemantics(
                            stickTitle = stickTitle,
                            roleLabel = roleLabel,
                            axisX = axisX,
                            axisY = axisY,
                            localizedCentered = localizedCentered,
                            localizedDeflection = localizedDeflection,
                        ),
                    ),
            ) {
                val r = size.minDimension / 2f
                val center = Offset(size.width / 2f, size.height / 2f)
                drawCircle(color = socketBg, radius = r, center = center)
                drawCircle(
                    color = ringStrokeColor,
                    radius = (r - ringStroke.width / 2f).coerceAtLeast(0f),
                    center = center,
                    style = ringStroke,
                )
                val maxTravel = r * 0.48f
                val puckCenter = Offset(center.x + animX * maxTravel, center.y + animY * maxTravel)
                drawCircle(color = puckColor, radius = r * 0.42f, center = puckCenter)
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                Text(
                    text = stickTitle,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = contentCs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = roleLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.primary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                PadNodeButton(
                    spec = clickSpec,
                    boundAction = boundClickAction,
                    pressed = clickPressed,
                    selected = clickSelected,
                    onClick = onClickStickButton,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/**
 * Dialog opened when the user taps any physical button on the Visual Controller Diagram:
 * shows every categorized Second Life in-world action so users can bind with 1 tap (or clear).
 */
@Composable
fun AssignGamepadButtonDialog(
    buttonSpec: GamepadButtonSpec,
    config: InputConfig,
    onBindAction: (WorldAction?) -> Unit,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val currentAction = config.actionForGamepadButton(buttonSpec.keyCode)
    var categoryFilter by remember { mutableStateOf<ActionCategory?>(null) }

    val filteredActions = remember(categoryFilter) {
        if (categoryFilter == null) {
            WorldAction.entries
        } else {
            WorldAction.entries.filter { it.category == categoryFilter }
        }
    }

    ThemedDialog(
        title = stringResource(FeatureSettingsR.string.settings_controller_mapping_dia_bind, stringResource(buttonSpec.fullNameRes)),
        subtitle = stringResource(
            FeatureSettingsR.string.settings_controller_mapping_dia_sl_default_current,
            stringResource(buttonSpec.secondLifeHintRes),
            currentAction?.let { stringResource(it.labelRes) }
                ?: viewerStringResource("settings_controller_mapping_unbound", "Unbound"),
        ),
        onDismissRequest = onDismiss,
        scrollableBody = false,
        dismissButton = {
            ThemedFlowActionRow(
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
                verticalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
                fillMaxWidth = false,
            ) {
                if (currentAction != null) {
                    ThemedButton(
                        onClick = { onBindAction(null) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("assign_pad_unbind"),
                        variant = ThemedButtonVariant.TEXT,
                    ) { Text(stringResource(FeatureSettingsR.string.settings_controller_mapping_dia_unbind)) }
                }
                ThemedButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("assign_pad_cancel"),
                    variant = ThemedButtonVariant.TEXT,
                ) { Text(viewerStringResource("settings_cache_settings_cancel", "Cancel")) }
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = {
                    val defaultAction = GamepadPreset.SL_STANDARD.bindings.entries
                        .firstOrNull { it.value == buttonSpec.keyCode }?.key
                    onBindAction(defaultAction)
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("assign_pad_sl_default"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Icon(LinkpointIcons.Action.ResetUndo, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                Text(stringResource(FeatureSettingsR.string.settings_controller_mapping_dia_sl_default))
            }
        },
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .adaptiveDialogListHeight(
                    columnScope = this,
                    unifiedScrollMaxHeight = 360.dp,
                )
                .selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            item(key = "assign_pad_category_chips") {
                ThemedFlowActionRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = LocalLinkpointDensity.current.microSpacing)
                        .selectableGroup(),
                    horizontalSpacing = 6.dp,
                ) {
                    ThemedChip(
                        selected = categoryFilter == null,
                        onClick = { categoryFilter = null },
                        label = { Text(viewerStringResource("settings_controller_mapping_dia_all", "All")) },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    )
                    for (cat in ActionCategory.entries) {
                        ThemedChip(
                            selected = categoryFilter == cat,
                            onClick = { categoryFilter = cat },
                            label = { Text(stringResource(cat.labelRes)) },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        )
                    }
                }
            }

            items(filteredActions, key = { it.name }) { action ->
                val existingButton = config.gamepadBindings[action] ?: 0
                val catLabel = stringResource(action.category.labelRes)
                val existingNote = when {
                    action == currentAction -> stringResource(
                        FeatureSettingsR.string.settings_controller_mapping_currently_bound,
                        buttonSpec.shortGlyph,
                    )

                    existingButton != 0 -> stringResource(
                        FeatureSettingsR.string.settings_controller_mapping_currently_on_reassign,
                        catLabel,
                        KeyChord.gamepadButtonLabel(existingButton),
                    )

                    else -> stringResource(
                        FeatureSettingsR.string.settings_controller_mapping_category_unbound,
                        catLabel,
                    )
                }
                ThemedRadioRow(
                    title = stringResource(action.labelRes),
                    summary = existingNote,
                    selected = action == currentAction,
                    onClick = {
                        onBindAction(action)
                    },
                    modifier = Modifier.testTag("assign_pad_action_${action.name.lowercase()}"),
                )
            }
        }
    }
}

/**
 * Interactive visual picker grid embedded inside the Action -> Gamepad Capture dialog so
 * users can either press a button on a physical controller OR tap any button visually.
 */
@Composable
fun VisualGamepadButtonPickerGrid(
    action: WorldAction,
    config: InputConfig,
    pressedButtons: Set<Int>,
    onPickButtonCode: (Int) -> Unit,
    modifier: Modifier = Modifier,
    onButtonFocusChanged: ((Int, Boolean) -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val currentCode = config.gamepadBindings[action] ?: 0
    val rows = remember {
        listOf(
            listOf(
                KeyEvent.KEYCODE_BUTTON_A,
                KeyEvent.KEYCODE_BUTTON_B,
                KeyEvent.KEYCODE_BUTTON_X,
                KeyEvent.KEYCODE_BUTTON_Y,
            ),
            listOf(
                KeyEvent.KEYCODE_BUTTON_L1,
                KeyEvent.KEYCODE_BUTTON_R1,
                KeyEvent.KEYCODE_BUTTON_L2,
                KeyEvent.KEYCODE_BUTTON_R2,
            ),
            listOf(
                KeyEvent.KEYCODE_DPAD_UP,
                KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_DPAD_RIGHT,
            ),
            listOf(
                KeyEvent.KEYCODE_BUTTON_THUMBL,
                KeyEvent.KEYCODE_BUTTON_THUMBR,
                KeyEvent.KEYCODE_BUTTON_SELECT,
                KeyEvent.KEYCODE_BUTTON_START,
            ),
        )
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
    ) {
        Text(
            text = stringResource(FeatureSettingsR.string.settings_controller_mapping_dia_or_tap_a_physical_controller),
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
        )
        for (rowCodes in rows) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                for (code in rowCodes) {
                    val spec = GamepadButtonCatalog.byKeyCode(code) ?: continue
                    val owner = config.actionForGamepadButton(code)
                    val localizedFullName = stringResource(spec.fullNameRes)
                    val localizedCurrentlyOwner = owner?.let {
                        stringResource(FeatureSettingsR.string.settings_controller_mapping_currently_owner, stringResource(it.labelRes))
                    }
                    val isCurrent = currentCode == code
                    val isPressed = code in pressedButtons
                    ThemedChip(
                        label = spec.shortGlyph,
                        onClick = { onPickButtonCode(code) },
                        selected = isCurrent || isPressed,
                        role = Role.RadioButton,
                        accent = if (isPressed) {
                            cs.primary
                        } else if (owner != null && owner != action) {
                            cs.tertiary
                        } else {
                            cs.secondary
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .onFocusChanged { onButtonFocusChanged?.invoke(code, it.isFocused) }
                            .semantics {
                                contentDescription = ControllerMappingAccessibility.pickerChipContentDescription(
                                    spec,
                                    owner,
                                    localizedFullName,
                                    localizedCurrentlyOwner,
                                )
                            }
                            .testTag("visual_pick_pad_$code"),
                    )
                }
            }
        }
    }
}
