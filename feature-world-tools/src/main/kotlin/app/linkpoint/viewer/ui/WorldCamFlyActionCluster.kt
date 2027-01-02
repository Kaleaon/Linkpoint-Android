package app.linkpoint.viewer.ui

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ScriptControlState
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.HudToolbarActionIds
import app.linkpoint.viewer.data.HudToolbarDisplayMode
import app.linkpoint.viewer.data.HudToolbarDockEdge
import app.linkpoint.viewer.data.HudToolbarLayoutSettings
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointPackGeometry
import app.linkpoint.viewer.theme.hudRecessedOverlayColors
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkpointHaptics
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedHudActionChip
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedHudIconButton
import app.linkpoint.viewer.ui.components.audioCustomAccessibilityAction
import app.linkpoint.viewer.ui.components.rememberEffectiveLinkpointMotion
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.world.HudOption
import app.linkpoint.viewer.world.WorldRenderEngine
import kotlin.math.abs
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
fun BoxScope.WorldCamFlyActionCluster(
    host: ViewerHost,
    renderer: WorldRenderEngine,
    bottomSlots: WorldHudBottomSlots,
    extraHudPadH: Dp,
    trailingDrawerClearance: Dp,
    hudBottomClearance: Dp,
    useExternalPlacement: Boolean = false,
    inputEnabled: Boolean = true,
    chatMiniFeedExpanded: Boolean,
    displayedHud: Long?,
    rlvaCanShowHud: Boolean,
    hudPanExpanded: Boolean,
    onHudPanExpandedChange: (Boolean) -> Unit,
    hudEditLayoutMode: Boolean,
    onHudEditLayoutModeChange: (Boolean) -> Unit,
    onHudScalePercentChange: (Int) -> Unit,
    isNarrowActionStack: Boolean,
    maxClusterWidthDp: Dp = Dp.Unspecified,
    actionChipMinHeight: Dp,
    actionSpacing: Dp = LocalLinkpointLook.current.densityTokens.listSpacing,
    actionClusterScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    isSeated: Boolean,
    isFlying: Boolean,
    isConnected: Boolean,
    isGroundSitting: Boolean,
    parcelAllowsFly: Boolean,
    rlvaCanFly: Boolean,
    rlvaCanSitGround: Boolean,
    rlvaCanUnsit: Boolean,
    hapticsEnabled: Boolean,
    scriptControls: ScriptControlState,
    upInteraction: MutableInteractionSource,
    downInteraction: MutableInteractionSource,
    onPulseVerticalStep: (Int) -> Unit,
    onCancelVerticalStep: () -> Unit,
    camMode: CameraMode,
    touchFirePressed: Boolean,
    onTouchFirePressedChange: (Boolean) -> Unit,
    camControlsExpanded: Boolean,
    onToggleCameraControls: () -> Unit,
    isCameraDecoupled: Boolean,
    localHoverHeight: Float,
    visibleHudIds: List<Long>,
    wornHuds: List<HudOption>,
    detachedSessionHuds: List<HudOption>,
    onOpenHudMenu: () -> Unit,
    onSizeChanged: (Int, Int) -> Unit,
    hudLowerOffsetActive: Boolean = false,
    onToggleHudLowerOffset: (() -> Unit)? = null,
    inlineCamGfxOverlayVisible: Boolean = false,
    onToggleInlineCamGfxOverlay: (() -> Unit)? = null,
    toolbarLayout: HudToolbarLayoutSettings = HudToolbarLayoutSettings.DEFAULT,
    toolbarActiveIndicators: HudToolbarActiveIndicators = HudToolbarActiveIndicators(),
    onDispatchToolbarAction: ((String) -> Unit)? = null,
    onRemoveToolbarButton: ((HudToolbarDockEdge, String) -> Unit)? = null,
    onChangeToolbarDisplayMode: ((HudToolbarDockEdge, HudToolbarDisplayMode) -> Unit)? = null,
    onOpenToolbarButtonsPicker: ((HudToolbarDockEdge) -> Unit)? = null,
    postureExpanded: Boolean = false,
    onPostureExpandedChange: ((Boolean) -> Unit)? = null,
    movementActionDispatcher: HudMovementActionDispatcher? = null,
) {
    val hostWindowView = LocalView.current
    val performHaptic = rememberHapticPerformer()
    val clampedActionScale = HudOverlayLayoutSettings.clampClusterScale(actionClusterScale)
    val scaledIconButtonGlyphSize = (24f * clampedActionScale).dp
    val scaledPostureIconSize = (22f * clampedActionScale).dp
    val resolvedActionChipMinHeight = actionChipMinHeight.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    val actionHorizontalAlignment = if (bottomSlots.isOneHandedActive) {
        bottomSlots.physicalCamFlyHorizontalAlignment
    } else {
        bottomSlots.camFlyHorizontalAlignment
    }
    val wideWornHudRowMinWidth = resolvedActionChipMinHeight * 4f + HUD_MIN_TOUCH_TARGET * 2f + actionSpacing * 5f
    val useCompactActionRows = isNarrowActionStack ||
        bottomSlots.isOneHandedActive ||
        (maxClusterWidthDp.isSpecified && maxClusterWidthDp < wideWornHudRowMinWidth)
    val hudIconButtonSize = Modifier
        .size(resolvedActionChipMinHeight)
        .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
    Column(
        (
            if (useExternalPlacement) {
                Modifier
            } else {
                Modifier
                    .align(bottomSlots.camFlyAlignment)
                    .padding(
                        start = LocalLinkpointDensity.current.screenPadding + extraHudPadH,
                        end = if (bottomSlots.camFlyHorizontalAlignment == Alignment.End) {
                            maxOf(LocalLinkpointDensity.current.screenPadding + extraHudPadH, trailingDrawerClearance)
                        } else {
                            LocalLinkpointDensity.current.screenPadding + extraHudPadH
                        },
                        top = LocalLinkpointDensity.current.cardPadding,
                        bottom = hudBottomClearance,
                    )
            }
            )
            .onSizeChanged { onSizeChanged(it.width, it.height) },
        horizontalAlignment = actionHorizontalAlignment,
        verticalArrangement = Arrangement.spacedBy(
            minOf(actionSpacing, LocalLinkpointLook.current.densityTokens.sectionSpacing),
        ),
    ) {
        val motion = rememberEffectiveLinkpointMotion()
        if (displayedHud != null && rlvaCanShowHud) {
            AnimatedVisibility(
                visible = hudPanExpanded || hudEditLayoutMode,
                enter = motion.expandEnterTransition(),
                exit = motion.shrinkExitTransition(),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(actionSpacing),
                    modifier = Modifier.testTag("world_hud_pan_cluster"),
                ) {
                    ThemedHudIconButton(
                        onClick = {
                            performHaptic(HapticEffect.SLIDER_STEP)
                            renderer.nudgeHudOffset(0f, HUD_PAN_STEP)
                        },
                        enabled = inputEnabled,
                        recessed = chatMiniFeedExpanded,
                        modifier = hudIconButtonSize.testTag("world_hud_pan_up"),
                    ) {
                        Icon(
                            LinkpointIcons.Nav.ChevronUp,
                            contentDescription = stringResource(FeatureWorldToolsR.string.world_hud_pan_up_cd),
                            modifier = Modifier.size(scaledIconButtonGlyphSize),
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(actionSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ThemedHudIconButton(
                            onClick = {
                                performHaptic(HapticEffect.SLIDER_STEP)
                                renderer.nudgeHudOffset(HUD_PAN_STEP, 0f)
                            },
                            enabled = inputEnabled,
                            recessed = chatMiniFeedExpanded,
                            modifier = hudIconButtonSize.testTag("world_hud_pan_left"),
                        ) {
                            Icon(
                                LinkpointIcons.Nav.ChevronLeft,
                                contentDescription = stringResource(FeatureWorldToolsR.string.world_hud_pan_left_cd),
                                modifier = Modifier.size(scaledIconButtonGlyphSize),
                            )
                        }
                        ThemedHudIconButton(
                            onClick = {
                                performHaptic(HapticEffect.SLIDER_STEP)
                                renderer.nudgeHudOffset(0f, -HUD_PAN_STEP)
                            },
                            enabled = inputEnabled,
                            recessed = chatMiniFeedExpanded,
                            modifier = hudIconButtonSize.testTag("world_hud_pan_down"),
                        ) {
                            Icon(
                                LinkpointIcons.Nav.ChevronDown,
                                contentDescription = stringResource(FeatureWorldToolsR.string.world_hud_pan_down_cd),
                                modifier = Modifier.size(scaledIconButtonGlyphSize),
                            )
                        }
                        ThemedHudIconButton(
                            onClick = {
                                performHaptic(HapticEffect.SLIDER_STEP)
                                renderer.nudgeHudOffset(-HUD_PAN_STEP, 0f)
                            },
                            enabled = inputEnabled,
                            recessed = chatMiniFeedExpanded,
                            modifier = hudIconButtonSize.testTag("world_hud_pan_right"),
                        ) {
                            Icon(
                                LinkpointIcons.Nav.ChevronRight,
                                contentDescription = stringResource(FeatureWorldToolsR.string.world_hud_pan_right_cd),
                                modifier = Modifier.size(scaledIconButtonGlyphSize),
                            )
                        }
                    }
                }
            }
            val renderHudPanToggle: @Composable () -> Unit = {
                ThemedHudIconButton(
                    onClick = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        onHudPanExpandedChange(!hudPanExpanded)
                    },
                    enabled = inputEnabled,
                    active = hudPanExpanded || hudEditLayoutMode,
                    recessed = chatMiniFeedExpanded,
                    modifier = hudIconButtonSize.testTag("world_hud_pan_toggle"),
                ) {
                    Icon(
                        LinkpointIcons.World.ControlCamera,
                        contentDescription = stringResource(FeatureWorldToolsR.string.world_hud_pan_toggle_cd),
                        modifier = Modifier.size(scaledIconButtonGlyphSize),
                    )
                }
            }
            val renderHudScaleDown: @Composable () -> Unit = {
                ThemedHudIconButton(
                    onClick = {
                        renderer.adjustHudScale(-HUD_SCALE_STEP)
                        onHudScalePercentChange((renderer.hudScaleFactor * 100f).roundToInt())
                    },
                    enabled = inputEnabled,
                    recessed = chatMiniFeedExpanded,
                    modifier = hudIconButtonSize.testTag("world_hud_scale_down"),
                ) {
                    Icon(
                        LinkpointIcons.Action.Decrease,
                        contentDescription = stringResource(FeatureWorldToolsR.string.world_hud_scale_decrease_cd),
                        modifier = Modifier.size(scaledIconButtonGlyphSize),
                    )
                }
            }
            val renderHudScaleUp: @Composable () -> Unit = {
                ThemedHudIconButton(
                    onClick = {
                        renderer.adjustHudScale(HUD_SCALE_STEP)
                        onHudScalePercentChange((renderer.hudScaleFactor * 100f).roundToInt())
                    },
                    enabled = inputEnabled,
                    recessed = chatMiniFeedExpanded,
                    modifier = hudIconButtonSize.testTag("world_hud_scale_up"),
                ) {
                    Icon(
                        LinkpointIcons.Action.Add,
                        contentDescription = stringResource(FeatureWorldToolsR.string.world_hud_scale_increase_cd),
                        modifier = Modifier.size(scaledIconButtonGlyphSize),
                    )
                }
            }
            val renderHudResetLayout: @Composable () -> Unit = {
                ThemedHudIconButton(
                    onClick = {
                        renderer.resetHudLayout()
                        onHudScalePercentChange((renderer.hudScaleFactor * 100f).roundToInt())
                    },
                    enabled = inputEnabled,
                    recessed = chatMiniFeedExpanded,
                    modifier = hudIconButtonSize.testTag("world_hud_reset_layout"),
                ) {
                    Icon(
                        LinkpointIcons.World.FocusCameraSoft,
                        contentDescription = stringResource(FeatureWorldToolsR.string.world_hud_scale_reset_cd),
                        modifier = Modifier.size(scaledIconButtonGlyphSize),
                    )
                }
            }
            val renderHudLowerOffsetChip: (@Composable () -> Unit)? = onToggleHudLowerOffset?.let { onToggle ->
                {
                    val lowerOffsetCd = stringResource(FeatureWorldToolsR.string.world_hud_lower_offset_cd)
                    val lowerOffsetState = stringResource(
                        if (hudLowerOffsetActive) {
                            FeatureWorldToolsR.string.world_hud_lower_offset_active_state
                        } else {
                            FeatureWorldToolsR.string.world_hud_lower_offset_normal_state
                        },
                    )
                    ThemedHudChip(
                        label = stringResource(FeatureWorldToolsR.string.world_hud_lower_offset_chip),
                        onClick = onToggle,
                        icon = LinkpointIcons.World.Object3d,
                        selected = hudLowerOffsetActive,
                        enabled = inputEnabled,
                        contentDescription = lowerOffsetCd,
                        stateDescription = lowerOffsetState,
                        recessed = chatMiniFeedExpanded,
                        allowHairlineTab = false,
                        scale = actionClusterScale,
                        modifier = Modifier
                            .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = resolvedActionChipMinHeight)
                            .testTag("world_hud_lower_offset_toggle"),
                    )
                }
            }
            if (useCompactActionRows) {
                // On narrow phones (< 430dp) or one-handed mode, collapse worn-HUD scale/pan buttons behind Adjust HUD until active.
                AnimatedVisibility(
                    visible = hudEditLayoutMode,
                    enter = motion.expandEnterTransition(),
                    exit = motion.shrinkExitTransition(),
                ) {
                    Column(
                        horizontalAlignment = actionHorizontalAlignment,
                        verticalArrangement = Arrangement.spacedBy(actionSpacing),
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(actionSpacing),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            renderHudPanToggle()
                            renderHudResetLayout()
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(actionSpacing),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            renderHudScaleDown()
                            renderHudScaleUp()
                        }
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(actionSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    renderHudLowerOffsetChip?.invoke()
                    ThemedHudChip(
                        label = stringResource(FeatureWorldToolsR.string.world_world_adjust_hud),
                        onClick = { onHudEditLayoutModeChange(!hudEditLayoutMode) },
                        icon = LinkpointIcons.Action.MoveObject,
                        selected = hudEditLayoutMode,
                        enabled = inputEnabled,
                        recessed = chatMiniFeedExpanded,
                        allowHairlineTab = false,
                        scale = actionClusterScale,
                        modifier = Modifier
                            .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = resolvedActionChipMinHeight)
                            .testTag("world_hud_adjust_toggle"),
                    )
                }
            } else {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(actionSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    renderHudLowerOffsetChip?.invoke()
                    ThemedHudChip(
                        label = stringResource(FeatureWorldToolsR.string.world_world_adjust_hud),
                        onClick = { onHudEditLayoutModeChange(!hudEditLayoutMode) },
                        icon = LinkpointIcons.Action.MoveObject,
                        selected = hudEditLayoutMode,
                        enabled = inputEnabled,
                        recessed = chatMiniFeedExpanded,
                        allowHairlineTab = false,
                        scale = actionClusterScale,
                        modifier = Modifier
                            .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = resolvedActionChipMinHeight)
                            .testTag("world_hud_adjust_toggle"),
                    )
                    renderHudPanToggle()
                    renderHudScaleDown()
                    renderHudScaleUp()
                    renderHudResetLayout()
                }
            }
        }

        var localPostureExpanded by rememberSaveable { mutableStateOf(false) }
        val effectivePostureExpanded = if (onPostureExpandedChange != null) postureExpanded else localPostureExpanded
        val setPostureExpanded: (Boolean) -> Unit = { next ->
            if (onPostureExpandedChange != null) {
                onPostureExpandedChange(next)
            } else {
                localPostureExpanded = next
            }
        }
        LaunchedEffect(isFlying, isSeated) {
            if (isFlying || isSeated) {
                setPostureExpanded(false)
            }
        }
        val locomotion by host.session.locomotion.collectAsStateWithLifecycle()
        val movementActionState = HudMovementActionState(
            isConnected = isConnected,
            isSeated = isSeated,
            isGroundSitting = isGroundSitting,
            isFlying = isFlying,
            isLocomotionFlying = locomotion.isFlying || locomotion.isFlyingSlow,
            isFalling = locomotion.isFalling,
            isJumping = locomotion.isJumping,
            parcelAllowsFly = parcelAllowsFly,
            rlvaCanFly = rlvaCanFly,
            rlvaCanSitGround = rlvaCanSitGround,
            rlvaCanUnsit = rlvaCanUnsit,
            postureExpanded = effectivePostureExpanded,
        )
        val effectiveMovementDispatcher = movementActionDispatcher ?: createHudMovementActionDispatcher(
            host = host,
            stateProvider = { movementActionState },
            onSetPostureExpanded = setPostureExpanded,
            onCancelVerticalStep = onCancelVerticalStep,
            onPostureHaptic = { performHaptic(HapticEffect.CHIP_TAP) },
            onFlyToggleHaptic = { nextFly -> LinkpointHaptics.performToggle(hostWindowView, nextFly, hapticsEnabled) },
        )
        val showPostureExpander = movementActionState.postureEnabled
        val autoExpandVertical = isFlying || (isSeated && shouldShowVerticalButtons(isSeated, scriptControls))

        if (shouldShowVerticalButtons(isSeated, scriptControls)) {
            val useFlightLabels = shouldUseFlightVerticalLabels(isFlying, isSeated, scriptControls)
            val upLabel = stringResource(if (useFlightLabels) ViewerResourceBridge.stringResByName("world_world_up", "Up") else ViewerResourceBridge.stringResByName("world_world_jump", "Jump"))
            val downLabel = stringResource(if (useFlightLabels) ViewerResourceBridge.stringResByName("world_world_down", "Down") else ViewerResourceBridge.stringResByName("world_world_crouch", "Crouch"))
            if (autoExpandVertical || effectivePostureExpanded) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(actionSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    VerticalMovementButton(
                        label = upLabel,
                        interactionSource = upInteraction,
                        onStepClick = { onPulseVerticalStep(1) },
                        onSustainedHoldRelease = onCancelVerticalStep,
                        testTag = "world_fly_up",
                        minHeight = actionChipMinHeight,
                        enabled = inputEnabled,
                        recessed = chatMiniFeedExpanded,
                        scale = actionClusterScale,
                    )
                    VerticalMovementButton(
                        label = downLabel,
                        interactionSource = downInteraction,
                        onStepClick = { onPulseVerticalStep(-1) },
                        onSustainedHoldRelease = onCancelVerticalStep,
                        testTag = "world_fly_down",
                        minHeight = actionChipMinHeight,
                        enabled = inputEnabled,
                        recessed = chatMiniFeedExpanded,
                        scale = actionClusterScale,
                    )
                }
            }
        }

        if (shouldShowFireButton(camMode == CameraMode.MOUSELOOK, scriptControls)) {
            ContextualFireButton(
                pressed = touchFirePressed,
                onPressedChanged = { pressed ->
                    if (pressed && !touchFirePressed) {
                        performHaptic(HapticEffect.CHIP_TAP)
                    }
                    onTouchFirePressedChange(pressed)
                },
                enabled = inputEnabled,
            )
        }

        val bottomDisplayMode = toolbarLayout.displayModeFor(HudToolbarDockEdge.BOTTOM)
        val showBottomLabels = bottomDisplayMode == HudToolbarDisplayMode.ICONS_AND_LABELS
        val longPressHint = stringResource(FeatureWorldToolsR.string.hud_toolbar_long_press_hint)
        val hasToolbarContextMenu = onRemoveToolbarButton != null ||
            onChangeToolbarDisplayMode != null ||
            onOpenToolbarButtonsPicker != null

        val renderCamChip: @Composable () -> Unit = {
            var camMenuExpanded by remember { mutableStateOf(false) }
            val toggleInlineStripLabel = stringResource(FeatureWorldToolsR.string.world_cam_toggle_inline_strip_action)
            val toggleInlineStripAction = if (inputEnabled && onToggleInlineCamGfxOverlay != null) {
                audioCustomAccessibilityAction(
                    label = toggleInlineStripLabel,
                    hapticEffect = HapticEffect.CHIP_TAP,
                ) {
                    onToggleInlineCamGfxOverlay()
                    true
                }
            } else {
                null
            }
            Box {
                ThemedHudChip(
                    label = stringResource(ViewerResourceBridge.stringResByName("world_world_cam", "Cam")),
                    onClick = onToggleCameraControls,
                    onLongClick = if (hasToolbarContextMenu) {
                        { camMenuExpanded = true }
                    } else {
                        null
                    },
                    onLongClickLabel = longPressHint,
                    showLabel = showBottomLabels,
                    icon = LinkpointIcons.Media.Video,
                    selected = camControlsExpanded || inlineCamGfxOverlayVisible || isCameraDecoupled || abs(localHoverHeight) > 0.004f,
                    enabled = inputEnabled,
                    playInteractionSound = false, // ui-audio-quiet: chat mini-feed chip delegates toggle transition audio to host
                    recessed = chatMiniFeedExpanded,
                    allowHairlineTab = false,
                    scale = actionClusterScale,
                    modifier = Modifier
                        .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = actionChipMinHeight)
                        .then(
                            if (toggleInlineStripAction != null) {
                                Modifier.semantics {
                                    customActions = listOf(toggleInlineStripAction)
                                }
                            } else {
                                Modifier
                            },
                        )
                        .testTag("world_cam_controls_toggle"),
                )
                if (hasToolbarContextMenu) {
                    HudToolbarButtonContextMenu(
                        expanded = camMenuExpanded,
                        edge = HudToolbarDockEdge.BOTTOM,
                        actionId = HudToolbarActionIds.CORE_CAM,
                        currentDisplayMode = bottomDisplayMode,
                        onDismiss = { camMenuExpanded = false },
                        onRemoveButton = { onRemoveToolbarButton?.invoke(HudToolbarDockEdge.BOTTOM, HudToolbarActionIds.CORE_CAM) },
                        onOpenToolbarButtons = { onOpenToolbarButtonsPicker?.invoke(HudToolbarDockEdge.BOTTOM) },
                        onSelectDisplayMode = { mode -> onChangeToolbarDisplayMode?.invoke(HudToolbarDockEdge.BOTTOM, mode) },
                    )
                }
            }
        }
        val renderSitChip: @Composable () -> Unit = {
            var sitMenuExpanded by remember { mutableStateOf(false) }
            val sitLockedState = stringResource(ViewerResourceBridge.stringResByName("world_rlva_locked_state", "Locked by RLVa"))
            val sitEnabled = movementActionState.sitEnabled
            val sitRlvaLocked = movementActionState.sitRlvaLocked
            Box {
                ThemedHudActionChip(
                    label = stringResource(ViewerResourceBridge.stringResByName("world_world_sit", "Sit")),
                    icon = if (showBottomLabels) null else LinkpointIcons.Avatar.Sit,
                    showLabel = showBottomLabels,
                    onClick = {
                        val _ = effectiveMovementDispatcher.toggleSit()
                    },
                    onLongClick = if (hasToolbarContextMenu) {
                        { sitMenuExpanded = true }
                    } else {
                        null
                    },
                    onLongClickLabel = longPressHint,
                    enabled = inputEnabled && sitEnabled,
                    stateDescription = if (sitRlvaLocked) sitLockedState else null,
                    recessed = chatMiniFeedExpanded,
                    allowHairlineTab = false,
                    scale = actionClusterScale,
                    modifier = Modifier
                        .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = actionChipMinHeight)
                        .testTag("world_sit_ground_chip"),
                )
                if (hasToolbarContextMenu) {
                    HudToolbarButtonContextMenu(
                        expanded = sitMenuExpanded,
                        edge = HudToolbarDockEdge.BOTTOM,
                        actionId = HudToolbarActionIds.CORE_SIT,
                        currentDisplayMode = bottomDisplayMode,
                        onDismiss = { sitMenuExpanded = false },
                        onRemoveButton = { onRemoveToolbarButton?.invoke(HudToolbarDockEdge.BOTTOM, HudToolbarActionIds.CORE_SIT) },
                        onOpenToolbarButtons = { onOpenToolbarButtonsPicker?.invoke(HudToolbarDockEdge.BOTTOM) },
                        onSelectDisplayMode = { mode -> onChangeToolbarDisplayMode?.invoke(HudToolbarDockEdge.BOTTOM, mode) },
                    )
                }
            }
        }
        val renderFlyChip: @Composable () -> Unit = {
            if (!isSeated) {
                var flyMenuExpanded by remember { mutableStateOf(false) }
                val flyLockedState = stringResource(ViewerResourceBridge.stringResByName("world_rlva_locked_state", "Locked by RLVa"))
                val flyEnabled = movementActionState.flyEnabled
                val flyRlvaLocked = movementActionState.flyRlvaLocked
                val flyContentDescription = if (!parcelAllowsFly) {
                    stringResource(ViewerResourceBridge.stringResByName("world_fly_parcel_restricted_cd", "Fly (parcel restricts flying)"))
                } else {
                    stringResource(ViewerResourceBridge.stringResByName("world_world_fly", "Fly"))
                }
                Box {
                    ThemedHudChip(
                        label = stringResource(ViewerResourceBridge.stringResByName("world_world_fly", "Fly")),
                        icon = if (showBottomLabels) null else LinkpointIcons.Avatar.Fly,
                        showLabel = showBottomLabels,
                        onClick = {
                            val _ = effectiveMovementDispatcher.toggleFly()
                        },
                        onLongClick = if (hasToolbarContextMenu) {
                            { flyMenuExpanded = true }
                        } else {
                            null
                        },
                        onLongClickLabel = longPressHint,
                        selected = isFlying,
                        enabled = inputEnabled && flyEnabled,
                        contentDescription = flyContentDescription,
                        stateDescription = if (flyRlvaLocked) flyLockedState else null,
                        recessed = chatMiniFeedExpanded,
                        allowHairlineTab = false,
                        scale = actionClusterScale,
                        modifier = Modifier
                            .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = actionChipMinHeight)
                            .testTag("world_fly_chip"),
                    )
                    if (hasToolbarContextMenu) {
                        HudToolbarButtonContextMenu(
                            expanded = flyMenuExpanded,
                            edge = HudToolbarDockEdge.BOTTOM,
                            actionId = HudToolbarActionIds.CORE_FLY,
                            currentDisplayMode = bottomDisplayMode,
                            onDismiss = { flyMenuExpanded = false },
                            onRemoveButton = { onRemoveToolbarButton?.invoke(HudToolbarDockEdge.BOTTOM, HudToolbarActionIds.CORE_FLY) },
                            onOpenToolbarButtons = { onOpenToolbarButtonsPicker?.invoke(HudToolbarDockEdge.BOTTOM) },
                            onSelectDisplayMode = { mode -> onChangeToolbarDisplayMode?.invoke(HudToolbarDockEdge.BOTTOM, mode) },
                        )
                    }
                }
            }
        }
        val renderHudMenuChip: @Composable () -> Unit = {
            var hudMenuContextExpanded by remember { mutableStateOf(false) }
            Box {
                ThemedHudChip(
                    label = if (visibleHudIds.size > 1) {
                        stringResource(ViewerResourceBridge.stringResByName("world_hud_count_label", "HUD (%1\$d)"), visibleHudIds.size)
                    } else {
                        stringResource(ViewerResourceBridge.stringResByName("world_hud_label", "HUD"))
                    },
                    icon = if (showBottomLabels) null else LinkpointIcons.Layout.Layers,
                    showLabel = showBottomLabels,
                    onClick = onOpenHudMenu,
                    onLongClick = if (hasToolbarContextMenu) {
                        { hudMenuContextExpanded = true }
                    } else {
                        null
                    },
                    onLongClickLabel = longPressHint,
                    selected = visibleHudIds.isNotEmpty(),
                    enabled = inputEnabled,
                    recessed = chatMiniFeedExpanded,
                    allowHairlineTab = false,
                    scale = actionClusterScale,
                    modifier = Modifier
                        .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = resolvedActionChipMinHeight)
                        .testTag("world_hud_button"),
                )
                if (hasToolbarContextMenu) {
                    HudToolbarButtonContextMenu(
                        expanded = hudMenuContextExpanded,
                        edge = HudToolbarDockEdge.BOTTOM,
                        actionId = HudToolbarActionIds.CORE_WORN_HUDS,
                        currentDisplayMode = bottomDisplayMode,
                        onDismiss = { hudMenuContextExpanded = false },
                        onRemoveButton = { onRemoveToolbarButton?.invoke(HudToolbarDockEdge.BOTTOM, HudToolbarActionIds.CORE_WORN_HUDS) },
                        onOpenToolbarButtons = { onOpenToolbarButtonsPicker?.invoke(HudToolbarDockEdge.BOTTOM) },
                        onSelectDisplayMode = { mode -> onChangeToolbarDisplayMode?.invoke(HudToolbarDockEdge.BOTTOM, mode) },
                    )
                }
            }
        }

        val renderPostureToggleButton: @Composable () -> Unit = {
            if (showPostureExpander) {
                val postureStateText = stringResource(
                    if (effectivePostureExpanded) {
                        ViewerResourceBridge.stringResByName("a11y_state_expanded", "Expanded")
                    } else {
                        ViewerResourceBridge.stringResByName("a11y_state_collapsed", "Collapsed")
                    },
                )
                ThemedHudIconButton(
                    onClick = {
                        val _ = effectiveMovementDispatcher.togglePosture()
                    },
                    enabled = inputEnabled,
                    active = effectivePostureExpanded,
                    recessed = chatMiniFeedExpanded,
                    modifier = Modifier
                        .size(resolvedActionChipMinHeight)
                        .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
                        .semantics {
                            stateDescription = postureStateText
                        }
                        .testTag("world_posture_toggle"),
                ) {
                    Icon(
                        imageVector = if (effectivePostureExpanded) {
                            LinkpointIcons.Nav.ChevronDown
                        } else {
                            LinkpointIcons.Avatar.Stand
                        },
                        contentDescription = stringResource(ViewerResourceBridge.stringResByName("world_posture_controls_cd", "Posture controls")),
                        modifier = Modifier.size(scaledPostureIconSize),
                    )
                }
            }
        }

        val bottomButtons = toolbarLayout.buttonsFor(HudToolbarDockEdge.BOTTOM)
        val isDefaultBottomOrder = bottomButtons == HudToolbarActionIds.DEFAULT_BOTTOM_BUTTONS

        val renderBottomActionById: @Composable (String) -> Unit = { actionId ->
            when (actionId) {
                HudToolbarActionIds.CORE_POSTURE -> renderPostureToggleButton()

                HudToolbarActionIds.CORE_CAM -> renderCamChip()

                HudToolbarActionIds.CORE_SIT -> {
                    if (!isGroundSitting && !isFlying && (isSeated || effectivePostureExpanded || !isDefaultBottomOrder)) {
                        renderSitChip()
                    }
                }

                HudToolbarActionIds.CORE_FLY -> renderFlyChip()

                HudToolbarActionIds.CORE_WORN_HUDS -> {
                    if (wornHuds.isNotEmpty() || detachedSessionHuds.isNotEmpty()) {
                        renderHudMenuChip()
                    }
                }

                else -> {
                    val spec = HudToolbarActionCatalog.findById(actionId)
                    if (spec != null) {
                        HudToolbarCatalogChip(
                            spec = spec,
                            edge = HudToolbarDockEdge.BOTTOM,
                            displayMode = bottomDisplayMode,
                            active = HudToolbarActionCatalog.isActionActive(spec.id, toolbarActiveIndicators),
                            enabled = inputEnabled,
                            recessed = chatMiniFeedExpanded,
                            minHeight = resolvedActionChipMinHeight,
                            onClick = { onDispatchToolbarAction?.invoke(spec.id) },
                            onRemoveButton = { onRemoveToolbarButton?.invoke(HudToolbarDockEdge.BOTTOM, spec.id) },
                            onOpenToolbarButtons = { onOpenToolbarButtonsPicker?.invoke(HudToolbarDockEdge.BOTTOM) },
                            onSelectDisplayMode = { mode -> onChangeToolbarDisplayMode?.invoke(HudToolbarDockEdge.BOTTOM, mode) },
                            scale = actionClusterScale,
                        )
                    }
                }
            }
        }

        if (isDefaultBottomOrder && useCompactActionRows) {
            // Stack bottom-end action chips into compact rows on narrow phones (< 430dp) or one-handed mode.
            val showSitChip = !isGroundSitting && !isFlying
            val showSitRow = showSitChip && (isSeated || effectivePostureExpanded)
            val showHudChip = wornHuds.isNotEmpty() || detachedSessionHuds.isNotEmpty()
            if (showSitRow || showHudChip) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(actionSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (showSitRow) renderSitChip()
                    if (showHudChip) renderHudMenuChip()
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(actionSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                renderPostureToggleButton()
                renderCamChip()
                renderFlyChip()
            }
        } else if (bottomButtons.isNotEmpty()) {
            val useScrollingStrip = maxClusterWidthDp.isSpecified || !isDefaultBottomOrder
            if (useScrollingStrip) {
                val stripModifier = if (maxClusterWidthDp.isSpecified) {
                    Modifier
                        .widthIn(max = maxClusterWidthDp)
                        .testTag("world_bottom_action_strip")
                } else {
                    Modifier.testTag("world_bottom_action_strip")
                }
                LinkpointHorizontalScrollStrip(
                    modifier = stripModifier,
                    horizontalArrangement = Arrangement.spacedBy(actionSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (actionId in bottomButtons) {
                        renderBottomActionById(actionId)
                    }
                }
            } else {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(actionSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (actionId in bottomButtons) {
                        renderBottomActionById(actionId)
                    }
                }
            }
        }
    }
}

@Composable
fun VerticalMovementButton(
    label: String,
    interactionSource: MutableInteractionSource,
    onStepClick: () -> Unit,
    onSustainedHoldRelease: () -> Unit,
    testTag: String,
    minHeight: Dp = HUD_MIN_TOUCH_TARGET,
    enabled: Boolean = true,
    shape: Shape? = null,
    maxLines: Int = Int.MAX_VALUE,
    recessed: Boolean = false,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val chipScaleTokens = computeHudChipScaleTokens(
        scale = scale,
        densityTokens = look.densityTokens,
        minMetadataDp = LocalLinkpointPackGeometry.current.minMetadataDp,
    )
    val performHaptic = rememberHapticPerformer()
    val isPressed by interactionSource.collectIsPressedAsState()
    var pressStartedAtMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(enabled) {
        if (!enabled) {
            pressStartedAtMs = 0L
        }
    }
    LaunchedEffect(isPressed) {
        if (isPressed && enabled) {
            pressStartedAtMs = SystemClock.uptimeMillis()
            performHaptic(HapticEffect.MOVEMENT_PRESS)
        }
    }
    val effectiveMinHeight = minHeight.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    val recessedColors = if (recessed) {
        cs.hudRecessedOverlayColors(look, glassEnabled = LocalGlassEffectsEnabled.current)
    } else {
        null
    }
    ThemedButton(
        onClick = {
            val started = pressStartedAtMs
            pressStartedAtMs = 0L
            if (shouldTriggerTapStepPulse(started, SystemClock.uptimeMillis())) {
                onStepClick()
            } else {
                onSustainedHoldRelease()
            }
        },
        enabled = enabled,
        interactionSource = interactionSource,
        shape = shape,
        colors = recessedColors?.let {
            ButtonDefaults.filledTonalButtonColors(
                containerColor = it.surface,
                contentColor = it.content,
            )
        },
        border = recessedColors?.let {
            look.borderStroke(
                color = it.border,
                width = look.hudOverlayBorderWidth,
            )
        },
        contentPadding = PaddingValues(
            horizontal = (LocalLinkpointDensity.current.menuItemHorizontalPadding.value * chipScaleTokens.clampedScale).dp,
            vertical = (LocalLinkpointDensity.current.rowVerticalPadding.value * chipScaleTokens.clampedScale).dp,
        ),
        modifier = Modifier
            .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = effectiveMinHeight)
            .semantics { contentDescription = label }
            .testTag(testTag),
        variant = ThemedButtonVariant.TONAL,
    ) {
        Text(
            text = label,
            style = chipScaleTokens.scaleTextStyle(LocalTextStyle.current),
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private const val HUD_SCALE_STEP = 0.15f
private const val HUD_PAN_STEP = 0.12f
