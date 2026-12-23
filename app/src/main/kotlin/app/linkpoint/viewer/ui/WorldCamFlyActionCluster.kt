package app.linkpoint.viewer.ui

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CenterFocusWeak
import androidx.compose.material.icons.filled.ControlCamera
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ScriptControlState
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkpointHaptics
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFilledTonalIconButton
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.world.HudOption
import app.linkpoint.viewer.world.WorldRenderEngine
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun BoxScope.WorldCamFlyActionCluster(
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
    actionChipMinHeight: Dp,
    actionSpacing: Dp = LocalLinkpointLook.current.densityTokens.listSpacing,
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
) {
    val cs = MaterialTheme.colorScheme
    val hostWindowView = LocalView.current
    val performHaptic = rememberHapticPerformer()
    val resolvedActionChipMinHeight = actionChipMinHeight.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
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
                        start = 12.dp + extraHudPadH,
                        end = if (bottomSlots.camFlyHorizontalAlignment == Alignment.End) {
                            maxOf(12.dp + extraHudPadH, trailingDrawerClearance)
                        } else {
                            12.dp + extraHudPadH
                        },
                        top = 12.dp,
                        bottom = hudBottomClearance,
                    )
            }
            )
            .onSizeChanged { onSizeChanged(it.width, it.height) }
            .alpha(if (chatMiniFeedExpanded) 0.3f else 1f),
        horizontalAlignment = bottomSlots.camFlyHorizontalAlignment,
        verticalArrangement = Arrangement.spacedBy(actionSpacing),
    ) {
        if (displayedHud != null && rlvaCanShowHud) {
            AnimatedVisibility(
                visible = hudPanExpanded || hudEditLayoutMode,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(actionSpacing),
                    modifier = Modifier.testTag("world_hud_pan_cluster"),
                ) {
                    ThemedFilledTonalIconButton(
                        onClick = {
                            performHaptic(HapticEffect.SLIDER_STEP)
                            renderer.nudgeHudOffset(0f, HUD_PAN_STEP)
                        },
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = cs.hudOverlaySurface(),
                            contentColor = cs.onSurface,
                        ),
                        modifier = hudIconButtonSize.testTag("world_hud_pan_up"),
                    ) {
                        Icon(
                            Icons.Filled.KeyboardArrowUp,
                            contentDescription = stringResource(R.string.world_hud_pan_up_cd),
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(actionSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ThemedFilledTonalIconButton(
                            onClick = {
                                performHaptic(HapticEffect.SLIDER_STEP)
                                renderer.nudgeHudOffset(HUD_PAN_STEP, 0f)
                            },
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = cs.hudOverlaySurface(),
                                contentColor = cs.onSurface,
                            ),
                            modifier = hudIconButtonSize.testTag("world_hud_pan_left"),
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                                contentDescription = stringResource(R.string.world_hud_pan_left_cd),
                            )
                        }
                        ThemedFilledTonalIconButton(
                            onClick = {
                                performHaptic(HapticEffect.SLIDER_STEP)
                                renderer.nudgeHudOffset(0f, -HUD_PAN_STEP)
                            },
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = cs.hudOverlaySurface(),
                                contentColor = cs.onSurface,
                            ),
                            modifier = hudIconButtonSize.testTag("world_hud_pan_down"),
                        ) {
                            Icon(
                                Icons.Filled.KeyboardArrowDown,
                                contentDescription = stringResource(R.string.world_hud_pan_down_cd),
                            )
                        }
                        ThemedFilledTonalIconButton(
                            onClick = {
                                performHaptic(HapticEffect.SLIDER_STEP)
                                renderer.nudgeHudOffset(-HUD_PAN_STEP, 0f)
                            },
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = cs.hudOverlaySurface(),
                                contentColor = cs.onSurface,
                            ),
                            modifier = hudIconButtonSize.testTag("world_hud_pan_right"),
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = stringResource(R.string.world_hud_pan_right_cd),
                            )
                        }
                    }
                }
            }
            val renderHudPanToggle: @Composable () -> Unit = {
                ThemedFilledTonalIconButton(
                    onClick = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        onHudPanExpandedChange(!hudPanExpanded)
                    },
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = if (hudPanExpanded || hudEditLayoutMode) cs.primaryContainer else cs.hudOverlaySurface(),
                        contentColor = if (hudPanExpanded || hudEditLayoutMode) cs.onPrimaryContainer else cs.onSurface,
                    ),
                    modifier = hudIconButtonSize.testTag("world_hud_pan_toggle"),
                ) {
                    Icon(
                        Icons.Filled.ControlCamera,
                        contentDescription = stringResource(R.string.world_hud_pan_toggle_cd),
                    )
                }
            }
            val renderHudScaleDown: @Composable () -> Unit = {
                ThemedFilledTonalIconButton(
                    onClick = {
                        renderer.adjustHudScale(-HUD_SCALE_STEP)
                        onHudScalePercentChange((renderer.hudScaleFactor * 100f).roundToInt())
                    },
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = cs.hudOverlaySurface(),
                        contentColor = cs.onSurface,
                    ),
                    modifier = hudIconButtonSize.testTag("world_hud_scale_down"),
                ) {
                    Icon(Icons.Filled.Remove, contentDescription = stringResource(R.string.world_hud_scale_decrease_cd))
                }
            }
            val renderHudScaleUp: @Composable () -> Unit = {
                ThemedFilledTonalIconButton(
                    onClick = {
                        renderer.adjustHudScale(HUD_SCALE_STEP)
                        onHudScalePercentChange((renderer.hudScaleFactor * 100f).roundToInt())
                    },
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = cs.hudOverlaySurface(),
                        contentColor = cs.onSurface,
                    ),
                    modifier = hudIconButtonSize.testTag("world_hud_scale_up"),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.world_hud_scale_increase_cd))
                }
            }
            val renderHudResetLayout: @Composable () -> Unit = {
                ThemedFilledTonalIconButton(
                    onClick = {
                        renderer.resetHudLayout()
                        onHudScalePercentChange((renderer.hudScaleFactor * 100f).roundToInt())
                    },
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = cs.hudOverlaySurface(),
                        contentColor = cs.onSurface,
                    ),
                    modifier = hudIconButtonSize.testTag("world_hud_reset_layout"),
                ) {
                    Icon(Icons.Filled.CenterFocusWeak, contentDescription = stringResource(R.string.world_hud_scale_reset_cd))
                }
            }
            val renderHudLowerOffsetChip: (@Composable () -> Unit)? = onToggleHudLowerOffset?.let { onToggle ->
                {
                    val lowerOffsetCd = stringResource(R.string.world_hud_lower_offset_cd)
                    val lowerOffsetState = stringResource(
                        if (hudLowerOffsetActive) {
                            R.string.world_hud_lower_offset_active_state
                        } else {
                            R.string.world_hud_lower_offset_normal_state
                        },
                    )
                    ThemedChip(
                        selected = hudLowerOffsetActive,
                        onClick = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            onToggle()
                        },
                        shape = MaterialTheme.shapes.small,
                        leadingIcon = {
                            Icon(Icons.Filled.ViewInAr, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text(stringResource(R.string.world_hud_lower_offset_chip)) },
                        modifier = Modifier
                            .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = resolvedActionChipMinHeight)
                            .semantics {
                                contentDescription = lowerOffsetCd
                                stateDescription = lowerOffsetState
                            }
                            .testTag("world_hud_lower_offset_toggle"),
                    )
                }
            }
            if (isNarrowActionStack) {
                // On narrow phones (< 430dp), collapse worn-HUD scale/pan buttons behind Adjust HUD until active.
                AnimatedVisibility(
                    visible = hudEditLayoutMode,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    Column(
                        horizontalAlignment = bottomSlots.camFlyHorizontalAlignment,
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
                    ThemedChip(
                        selected = hudEditLayoutMode,
                        onClick = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            onHudEditLayoutModeChange(!hudEditLayoutMode)
                        },
                        shape = MaterialTheme.shapes.small,
                        leadingIcon = {
                            Icon(LinkpointIcons.Action.MoveObject, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text(stringResource(R.string.world_world_adjust_hud)) },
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
                    ThemedChip(
                        selected = hudEditLayoutMode,
                        onClick = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            onHudEditLayoutModeChange(!hudEditLayoutMode)
                        },
                        shape = MaterialTheme.shapes.small,
                        leadingIcon = {
                            Icon(LinkpointIcons.Action.MoveObject, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text(stringResource(R.string.world_world_adjust_hud)) },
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

        var postureExpanded by rememberSaveable { mutableStateOf(false) }
        LaunchedEffect(isFlying, isSeated) {
            if (isFlying || isSeated) {
                postureExpanded = false
            }
        }
        val showPostureExpander = !isSeated && !isFlying
        val autoExpandVertical = isFlying || (isSeated && shouldShowVerticalButtons(isSeated, scriptControls))

        if (shouldShowVerticalButtons(isSeated, scriptControls)) {
            val useFlightLabels = shouldUseFlightVerticalLabels(isFlying, isSeated, scriptControls)
            val upLabel = stringResource(if (useFlightLabels) R.string.world_world_up else R.string.world_world_jump)
            val downLabel = stringResource(if (useFlightLabels) R.string.world_world_down else R.string.world_world_crouch)
            if (autoExpandVertical || postureExpanded) {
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
                    )
                    VerticalMovementButton(
                        label = downLabel,
                        interactionSource = downInteraction,
                        onStepClick = { onPulseVerticalStep(-1) },
                        onSustainedHoldRelease = onCancelVerticalStep,
                        testTag = "world_fly_down",
                        minHeight = actionChipMinHeight,
                        enabled = inputEnabled,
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

        val renderCamChip: @Composable () -> Unit = {
            val toggleInlineStripLabel = stringResource(R.string.world_cam_toggle_inline_strip_action)
            ThemedChip(
                selected = camControlsExpanded || inlineCamGfxOverlayVisible || isCameraDecoupled || abs(localHoverHeight) > 0.004f,
                playInteractionSound = false,
                onClick = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    onToggleCameraControls()
                },
                shape = MaterialTheme.shapes.small,
                leadingIcon = {
                    Icon(Icons.Filled.Videocam, contentDescription = null, modifier = Modifier.size(16.dp))
                },
                label = { Text(stringResource(R.string.world_world_cam)) },
                modifier = Modifier
                    .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = actionChipMinHeight)
                    .then(
                        if (onToggleInlineCamGfxOverlay != null) {
                            Modifier.semantics {
                                customActions = listOf(
                                    CustomAccessibilityAction(toggleInlineStripLabel) {
                                        performHaptic(HapticEffect.CHIP_TAP)
                                        onToggleInlineCamGfxOverlay()
                                        true
                                    },
                                )
                            }
                        } else {
                            Modifier
                        },
                    )
                    .testTag("world_cam_controls_toggle"),
            )
        }
        val renderSitChip: @Composable () -> Unit = {
            val sitLockedState = stringResource(R.string.world_rlva_locked_state)
            val locomotion by host.session.locomotion.collectAsStateWithLifecycle()
            val sitEnabled = isSitChipEnabled(
                isConnected = isConnected,
                isSeated = isSeated,
                rlvaCanSitGround = rlvaCanSitGround,
                rlvaCanUnsit = rlvaCanUnsit,
                isFlying = isFlying || locomotion.isFlying || locomotion.isFlyingSlow,
                isFalling = locomotion.isFalling,
                isJumping = locomotion.isJumping,
            )
            val sitRlvaLocked = isSitChipRlvaLocked(
                isSeated = isSeated,
                rlvaCanSitGround = rlvaCanSitGround,
                rlvaCanUnsit = rlvaCanUnsit,
            )
            ThemedChip(
                selected = false,
                enabled = sitEnabled,
                onClick = {
                    if (host.session.state.value == ConnectionState.CONNECTED && host.session.sitOnGround()) {
                        performHaptic(HapticEffect.CHIP_TAP)
                    }
                },
                shape = MaterialTheme.shapes.small,
                label = { Text(stringResource(R.string.world_world_sit)) },
                modifier = Modifier
                    .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = actionChipMinHeight)
                    .semantics {
                        if (sitRlvaLocked) {
                            stateDescription = sitLockedState
                        }
                    }
                    .testTag("world_sit_ground_chip"),
            )
        }
        val renderFlyChip: @Composable () -> Unit = {
            if (!isSeated) {
                val flyLockedState = stringResource(R.string.world_rlva_locked_state)
                val flyEnabled = isFlyChipEnabled(
                    isConnected = isConnected,
                    isFlying = isFlying,
                    rlvaCanFly = rlvaCanFly,
                )
                val flyRlvaLocked = isFlyChipRlvaLocked(
                    isFlying = isFlying,
                    rlvaCanFly = rlvaCanFly,
                )
                ThemedChip(
                    selected = isFlying,
                    enabled = flyEnabled,
                    onClick = {
                        if (host.session.state.value == ConnectionState.CONNECTED) {
                            val nextFly = !host.session.isFlying.value
                            host.session.setFlying(nextFly)
                            if (host.session.isFlying.value == nextFly) {
                                LinkpointHaptics.performToggle(hostWindowView, nextFly, hapticsEnabled)
                                if (!nextFly) {
                                    onCancelVerticalStep()
                                }
                            }
                        }
                    },
                    shape = MaterialTheme.shapes.small,
                    label = { Text(stringResource(R.string.world_world_fly)) },
                    modifier = run {
                        val flyContentDescription = if (!parcelAllowsFly) {
                            stringResource(R.string.world_fly_parcel_restricted_cd)
                        } else {
                            stringResource(R.string.world_world_fly)
                        }
                        Modifier
                            .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = actionChipMinHeight)
                            .semantics {
                                contentDescription = flyContentDescription
                                if (flyRlvaLocked) {
                                    stateDescription = flyLockedState
                                }
                            }
                            .testTag("world_fly_chip")
                    },
                )
            }
        }
        val renderHudMenuChip: @Composable () -> Unit = {
            ThemedChip(
                selected = visibleHudIds.isNotEmpty(),
                onClick = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    onOpenHudMenu()
                },
                shape = MaterialTheme.shapes.small,
                label = {
                    Text(
                        if (visibleHudIds.size > 1) {
                            stringResource(R.string.world_hud_count_label, visibleHudIds.size)
                        } else {
                            stringResource(R.string.world_hud_label)
                        },
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = resolvedActionChipMinHeight)
                    .testTag("world_hud_button"),
            )
        }

        val renderPostureToggleButton: @Composable () -> Unit = {
            if (showPostureExpander) {
                val postureStateText = stringResource(
                    if (postureExpanded) {
                        R.string.a11y_state_expanded
                    } else {
                        R.string.a11y_state_collapsed
                    },
                )
                ThemedFilledTonalIconButton(
                    onClick = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        postureExpanded = !postureExpanded
                    },
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = if (postureExpanded) {
                            cs.primaryContainer
                        } else {
                            cs.hudOverlaySurface()
                        },
                        contentColor = if (postureExpanded) cs.onPrimaryContainer else cs.onSurface,
                    ),
                    modifier = Modifier
                        .size(resolvedActionChipMinHeight)
                        .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
                        .semantics {
                            stateDescription = postureStateText
                        }
                        .testTag("world_posture_toggle"),
                ) {
                    Icon(
                        imageVector = if (postureExpanded) {
                            Icons.Filled.KeyboardArrowDown
                        } else {
                            Icons.Filled.AccessibilityNew
                        },
                        contentDescription = stringResource(R.string.world_posture_controls_cd),
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }

        if (isNarrowActionStack) {
            // Stack bottom-end action chips into compact rows on narrow phones (< 430dp).
            val showSitChip = !isGroundSitting && !isFlying
            val showSitRow = showSitChip && (isSeated || postureExpanded)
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
        } else {
            Row(
                horizontalArrangement = Arrangement.spacedBy(actionSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                renderPostureToggleButton()
                renderCamChip()
                if (!isGroundSitting && !isFlying) {
                    if (isSeated || postureExpanded) {
                        renderSitChip()
                    }
                }
                renderFlyChip()
                if (wornHuds.isNotEmpty() || detachedSessionHuds.isNotEmpty()) renderHudMenuChip()
            }
        }
    }
}

@Composable
internal fun VerticalMovementButton(
    label: String,
    interactionSource: MutableInteractionSource,
    onStepClick: () -> Unit,
    onSustainedHoldRelease: () -> Unit,
    testTag: String,
    minHeight: Dp = HUD_MIN_TOUCH_TARGET,
    enabled: Boolean = true,
    shape: Shape? = null,
    maxLines: Int = Int.MAX_VALUE,
) {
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
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
        modifier = Modifier
            .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = effectiveMinHeight)
            .semantics { contentDescription = label }
            .testTag(testTag),
        variant = ThemedButtonVariant.TONAL,
    ) {
        Text(label, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
    }
}

private const val HUD_SCALE_STEP = 0.15f
private const val HUD_PAN_STEP = 0.12f
