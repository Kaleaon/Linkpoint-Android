package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.FrutigerAeroAccessibilityPolicy
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.RadialHudPerimeterStyle
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.hudRecessedOverlayBorderColor
import app.linkpoint.viewer.theme.hudRecessedOverlaySurface
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.audioCustomAccessibilityAction
import app.linkpoint.viewer.ui.components.drawArtDecoJoystickReticle
import app.linkpoint.viewer.ui.components.drawFrutigerAeroOrbGloss
import app.linkpoint.viewer.ui.components.drawMacAquaGelOrb
import app.linkpoint.viewer.ui.components.drawPipBoyJoystickReticle
import app.linkpoint.viewer.ui.components.drawStargateJoystickReticle
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.liquidGlassSurface
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.resolveArtDecoJoystickKnobColors
import app.linkpoint.viewer.ui.components.resolveArtDecoRadialHudColors
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroGlossColors
import app.linkpoint.viewer.ui.components.resolveMacAquaGelStyle
import app.linkpoint.viewer.ui.components.resolveStargateJoystickKnobColors
import app.linkpoint.viewer.ui.components.resolveStargateRadialChevronColors
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/** Localized TalkBack custom-action labels for [VirtualTouchJoystick]. */
data class VirtualJoystickActionLabels(
    val moveForward: String,
    val moveBackward: String,
    val turnLeft: String,
    val turnRight: String,
    val strafeLeft: String,
    val strafeRight: String,
    val switchToDpad: String,
)

/**
 * Pure, JVM-testable keyboard, focus-ring contrast, and TalkBack custom-action helper for
 * [VirtualTouchJoystick] (WCAG 2.2 SC 2.1.1, SC 2.4.7, SC 2.5.7, SC 4.1.2).
 */
object VirtualJoystickAccessibility {
    const val WALK_KNOB_MAGNITUDE: Float = 0.65f
    const val RUN_KNOB_MAGNITUDE: Float = 1.0f
    const val DEFAULT_STEP_PULSE_MS: Long = 350L

    fun directionForKey(key: Key): JoystickDirection? = when (key) {
        Key.DirectionUp, Key.W -> JoystickDirection.FORWARD
        Key.DirectionDown, Key.S -> JoystickDirection.BACKWARD
        Key.DirectionLeft, Key.A -> JoystickDirection.LEFT
        Key.DirectionRight, Key.D -> JoystickDirection.RIGHT
        else -> null
    }

    fun isShiftKey(key: Key): Boolean = key == Key.ShiftLeft || key == Key.ShiftRight

    fun resolveKeysState(
        pressedDirections: Set<JoystickDirection>,
        horizontalMode: JoystickHorizontalMode,
        shiftHeld: Boolean,
    ): Pair<TouchJoystickState, Pair<Float, Float>> {
        val forwardDir = (if (JoystickDirection.FORWARD in pressedDirections) 1 else 0) +
            (if (JoystickDirection.BACKWARD in pressedDirections) -1 else 0)
        // Positive horizontal axis = left (CCW turn / strafe left); negative = right (CW turn / strafe right).
        val horizDir = (if (JoystickDirection.LEFT in pressedDirections) 1 else 0) +
            (if (JoystickDirection.RIGHT in pressedDirections) -1 else 0)
        if (forwardDir == 0 && horizDir == 0) {
            return TouchJoystickState.NEUTRAL to (0f to 0f)
        }
        val strafeDir = if (horizontalMode == JoystickHorizontalMode.STRAFE) horizDir else 0
        val turnRate = if (horizontalMode == JoystickHorizontalMode.TURN) horizDir.toFloat() else 0f
        val runDetent = shiftHeld && (forwardDir != 0 || strafeDir != 0)
        val knobMag = if (runDetent) RUN_KNOB_MAGNITUDE else WALK_KNOB_MAGNITUDE
        val knobNormX = (-horizDir).toFloat() * knobMag
        val knobNormY = forwardDir.toFloat() * knobMag
        return TouchJoystickState(
            forwardDir = forwardDir,
            strafeDir = strafeDir,
            turnRate = turnRate,
            runDetent = runDetent,
            active = true,
        ) to (knobNormX to knobNormY)
    }

    fun handleJoystickKeyEvent(
        key: Key,
        type: KeyEventType,
        isShiftPressed: Boolean,
        pressedDirections: MutableSet<JoystickDirection>,
        horizontalMode: JoystickHorizontalMode,
        onStateResolved: (TouchJoystickState, Pair<Float, Float>) -> Unit,
    ): Boolean {
        val dir = directionForKey(key)
        if (dir != null) {
            return when (type) {
                KeyEventType.KeyDown -> {
                    pressedDirections += dir
                    val (state, knob) = resolveKeysState(pressedDirections, horizontalMode, isShiftPressed)
                    onStateResolved(state, knob)
                    true
                }

                KeyEventType.KeyUp -> {
                    pressedDirections -= dir
                    val (state, knob) = resolveKeysState(pressedDirections, horizontalMode, isShiftPressed)
                    onStateResolved(state, knob)
                    true
                }

                else -> false
            }
        }
        if (isShiftKey(key) && pressedDirections.isNotEmpty()) {
            return when (type) {
                KeyEventType.KeyDown -> {
                    val (state, knob) = resolveKeysState(pressedDirections, horizontalMode, shiftHeld = true)
                    onStateResolved(state, knob)
                    true
                }

                KeyEventType.KeyUp -> {
                    val (state, knob) = resolveKeysState(pressedDirections, horizontalMode, shiftHeld = false)
                    onStateResolved(state, knob)
                    true
                }

                else -> false
            }
        }
        return false
    }

    fun buildJoystickSemantics(
        contentDescription: String,
        stateDescription: String,
        horizontalMode: JoystickHorizontalMode,
        labels: VirtualJoystickActionLabels,
        onStepDirection: (JoystickDirection) -> Unit,
        onSwitchToDpad: (() -> Unit)? = null,
        performUiAudio: (UiInteractionSound) -> Unit = {},
    ): SemanticsPropertyReceiver.() -> Unit = {
        this.contentDescription = contentDescription
        this.stateDescription = stateDescription
        customActions = buildList {
            add(
                audioCustomAccessibilityAction(labels.moveForward, performUiAudio) {
                    onStepDirection(JoystickDirection.FORWARD)
                    true
                },
            )
            add(
                audioCustomAccessibilityAction(labels.moveBackward, performUiAudio) {
                    onStepDirection(JoystickDirection.BACKWARD)
                    true
                },
            )
            if (horizontalMode == JoystickHorizontalMode.TURN) {
                add(
                    audioCustomAccessibilityAction(labels.turnLeft, performUiAudio) {
                        onStepDirection(JoystickDirection.LEFT)
                        true
                    },
                )
                add(
                    audioCustomAccessibilityAction(labels.turnRight, performUiAudio) {
                        onStepDirection(JoystickDirection.RIGHT)
                        true
                    },
                )
            } else {
                add(
                    audioCustomAccessibilityAction(labels.strafeLeft, performUiAudio) {
                        onStepDirection(JoystickDirection.LEFT)
                        true
                    },
                )
                add(
                    audioCustomAccessibilityAction(labels.strafeRight, performUiAudio) {
                        onStepDirection(JoystickDirection.RIGHT)
                        true
                    },
                )
            }
            if (onSwitchToDpad != null) {
                add(
                    audioCustomAccessibilityAction(labels.switchToDpad, performUiAudio) {
                        onSwitchToDpad()
                        true
                    },
                )
            }
        }
    }

    fun resolveFocusRingColor(
        preferredFocusColor: Color,
        surface: Color,
        chromeFloor: Double = ColorContrast.WCAG_AA_CHROME,
    ): Color = ColorContrast.ensureMinContrast(
        fg = preferredFocusColor,
        bg = surface,
        minRatio = chromeFloor,
    )
}

fun resolveJoystickGestureExclusionRect(
    inputEnabled: Boolean,
    size: IntSize,
): Rect {
    if (!inputEnabled || size.width <= 0 || size.height <= 0) {
        return Rect.Zero
    }
    return Rect(
        left = 0f,
        top = 0f,
        right = size.width.toFloat(),
        bottom = size.height.toFloat(),
    )
}

/**
 * Theme-faithful on-screen virtual analog thumbstick for one-handed 3D avatar movement.
 * Uses only `MaterialTheme.colorScheme`, `LocalLinkpointLook`, and `LocalLinkpointLayout` tokens so
 * it blends seamlessly across all palettes and layout packs while remaining operable via keyboard,
 * Switch Access, and TalkBack.
 */
@Composable
fun VirtualTouchJoystick(
    horizontalMode: JoystickHorizontalMode,
    onStateChanged: (TouchJoystickState) -> Unit,
    modifier: Modifier = Modifier,
    diameter: Dp = 136.dp,
    onDiscreteStep: ((JoystickDirection) -> Unit)? = null,
    onSwitchToDpad: (() -> Unit)? = null,
    inputEnabled: Boolean = true,
    recessed: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val layout = LocalLinkpointLayout.current
    val density = LocalDensity.current
    val windowInfo = LocalWindowInfo.current
    val scope = rememberCoroutineScope()
    val performHaptic = rememberHapticPerformer()
    val maxRadiusPx = with(density) { (diameter * 0.34f).toPx() }
    val effectiveInputEnabled = inputEnabled && windowInfo.isWindowFocused
    val currentHorizontalMode by rememberUpdatedState(horizontalMode)
    val currentMaxRadiusPx by rememberUpdatedState(maxRadiusPx)
    val currentOnStateChanged by rememberUpdatedState(onStateChanged)
    val currentOnDiscreteStep by rememberUpdatedState(onDiscreteStep)
    val currentOnSwitchToDpad by rememberUpdatedState(onSwitchToDpad)
    val currentInputEnabled by rememberUpdatedState(effectiveInputEnabled)

    var knobNormX by remember { mutableFloatStateOf(0f) }
    var knobNormY by remember { mutableFloatStateOf(0f) }
    var isPressed by remember { mutableStateOf(false) }
    var isRunDetent by remember { mutableStateOf(false) }
    var isShiftHeld by remember { mutableStateOf(false) }
    val pressedDirections = remember { mutableSetOf<JoystickDirection>() }
    var stepPulseJob by remember { mutableStateOf<Job?>(null) }

    fun resetToNeutral() {
        stepPulseJob?.cancel()
        pressedDirections.clear()
        knobNormX = 0f
        knobNormY = 0f
        isPressed = false
        isRunDetent = false
        isShiftHeld = false
        currentOnStateChanged(TouchJoystickState.NEUTRAL)
    }

    fun triggerDiscreteStep(direction: JoystickDirection) {
        if (!currentInputEnabled) return
        val externalStep = currentOnDiscreteStep
        if (externalStep != null) {
            performHaptic(HapticEffect.MOVEMENT_PRESS)
            externalStep(direction)
            return
        }
        stepPulseJob?.cancel()
        val (state, knob) = VirtualJoystickAccessibility.resolveKeysState(
            pressedDirections = setOf(direction),
            horizontalMode = currentHorizontalMode,
            shiftHeld = false,
        )
        knobNormX = knob.first
        knobNormY = knob.second
        isPressed = state.active
        isRunDetent = state.runDetent
        performHaptic(HapticEffect.MOVEMENT_PRESS)
        currentOnStateChanged(state)
        stepPulseJob = scope.launch {
            try {
                delay(VirtualJoystickAccessibility.DEFAULT_STEP_PULSE_MS)
            } finally {
                if (pressedDirections.isEmpty()) {
                    knobNormX = 0f
                    knobNormY = 0f
                    isPressed = false
                    isRunDetent = false
                    currentOnStateChanged(TouchJoystickState.NEUTRAL)
                }
            }
        }
    }

    val joystickCd = stringResource(
        if (horizontalMode == JoystickHorizontalMode.TURN) {
            FeatureWorldToolsR.string.world_touch_joystick_turn_cd
        } else {
            FeatureWorldToolsR.string.world_touch_joystick_strafe_cd
        },
    )
    val joystickStateDesc = stringResource(
        when {
            isRunDetent -> ViewerResourceBridge.stringResByName("world_touch_joystick_state_running", "Running")
            isPressed -> ViewerResourceBridge.stringResByName("world_touch_joystick_state_active", "Moving")
            else -> ViewerResourceBridge.stringResByName("world_touch_joystick_state_neutral", "Neutral")
        },
    )
    val actionLabels = VirtualJoystickActionLabels(
        moveForward = stringResource(ViewerResourceBridge.stringResByName("world_touch_joystick_action_forward", "Move forward")),
        moveBackward = stringResource(ViewerResourceBridge.stringResByName("world_touch_joystick_action_backward", "Move backward")),
        turnLeft = stringResource(ViewerResourceBridge.stringResByName("world_touch_joystick_action_turn_left", "Turn left")),
        turnRight = stringResource(ViewerResourceBridge.stringResByName("world_touch_joystick_action_turn_right", "Turn right")),
        strafeLeft = stringResource(ViewerResourceBridge.stringResByName("world_touch_joystick_action_strafe_left", "Strafe left")),
        strafeRight = stringResource(ViewerResourceBridge.stringResByName("world_touch_joystick_action_strafe_right", "Strafe right")),
        switchToDpad = stringResource(ViewerResourceBridge.stringResByName("world_touch_joystick_action_switch_dpad", "Switch to D-Pad")),
    )

    DisposableEffect(Unit) {
        onDispose { resetToNeutral() }
    }

    LaunchedEffect(effectiveInputEnabled) {
        if (!effectiveInputEnabled) {
            resetToNeutral()
        }
    }

    LaunchedEffect(horizontalMode) {
        if (!currentInputEnabled) return@LaunchedEffect
        when {
            pressedDirections.isNotEmpty() -> {
                val (state, knob) = VirtualJoystickAccessibility.resolveKeysState(
                    pressedDirections = pressedDirections,
                    horizontalMode = horizontalMode,
                    shiftHeld = isShiftHeld,
                )
                knobNormX = knob.first
                knobNormY = knob.second
                isPressed = state.active
                isRunDetent = state.runDetent
                currentOnStateChanged(state)
            }

            isPressed -> {
                val (state, _) = VirtualJoystickMath.resolve(
                    dxPx = knobNormX * currentMaxRadiusPx,
                    dyPx = -knobNormY * currentMaxRadiusPx,
                    maxRadiusPx = currentMaxRadiusPx,
                    horizontalMode = horizontalMode,
                )
                isRunDetent = state.runDetent
                currentOnStateChanged(state)
            }
        }
    }

    val look = LocalLinkpointLook.current
    val captureShape = resolveJoystickCaptureShape(look)

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(diameter)
            .then(
                if (inputEnabled) {
                    Modifier.systemGestureExclusion { layoutCoordinates ->
                        resolveJoystickGestureExclusionRect(
                            inputEnabled = true,
                            size = layoutCoordinates.size,
                        )
                    }
                } else {
                    Modifier
                },
            )
            .onFocusChanged { focusState ->
                if (!focusState.isFocused && (pressedDirections.isNotEmpty() || isPressed)) {
                    resetToNeutral()
                }
            }
            .linkpointDpadCapture(
                shape = captureShape,
                enabled = inputEnabled,
                captureEnabled = effectiveInputEnabled,
                baseStateDescription = joystickStateDesc,
                onExitCapture = {
                    if (pressedDirections.isNotEmpty() || isPressed) {
                        resetToNeutral()
                    }
                },
                onCapturedKeyEvent = { event ->
                    if (!currentInputEnabled) return@linkpointDpadCapture false
                    isShiftHeld = event.isShiftPressed
                    VirtualJoystickAccessibility.handleJoystickKeyEvent(
                        key = event.key,
                        type = event.type,
                        isShiftPressed = event.isShiftPressed,
                        pressedDirections = pressedDirections,
                        horizontalMode = currentHorizontalMode,
                        onStateResolved = { state, knob ->
                            knobNormX = knob.first
                            knobNormY = knob.second
                            if (state.runDetent && !isRunDetent) {
                                performHaptic(HapticEffect.SELECTION_TICK)
                            } else if (state.active && !isPressed) {
                                performHaptic(HapticEffect.MOVEMENT_PRESS)
                            }
                            isPressed = state.active
                            isRunDetent = state.runDetent
                            currentOnStateChanged(state)
                        },
                    )
                },
            )
            .semantics(
                properties = VirtualJoystickAccessibility.buildJoystickSemantics(
                    contentDescription = joystickCd,
                    stateDescription = joystickStateDesc,
                    horizontalMode = horizontalMode,
                    labels = actionLabels,
                    onStepDirection = { dir -> triggerDiscreteStep(dir) },
                    onSwitchToDpad = currentOnSwitchToDpad?.let { callback ->
                        {
                            resetToNeutral()
                            callback()
                        }
                    },
                    performUiAudio = rememberUiAudioPerformer(),
                ),
            )
            .testTag("world_touch_joystick")
            .pointerInput(effectiveInputEnabled) {
                if (!effectiveInputEnabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!currentInputEnabled) return@awaitEachGesture
                    down.consume()
                    val center = Offset(size.width / 2f, size.height / 2f)
                    isPressed = true
                    performHaptic(HapticEffect.MOVEMENT_PRESS)

                    fun emitForPosition(pos: Offset) {
                        val (state, norm) = VirtualJoystickMath.resolve(
                            dxPx = pos.x - center.x,
                            dyPx = pos.y - center.y,
                            maxRadiusPx = currentMaxRadiusPx,
                            horizontalMode = currentHorizontalMode,
                        )
                        knobNormX = norm.first
                        knobNormY = norm.second
                        if (state.runDetent && !isRunDetent) {
                            performHaptic(HapticEffect.SELECTION_TICK)
                        }
                        isRunDetent = state.runDetent
                        currentOnStateChanged(state)
                    }

                    try {
                        emitForPosition(down.position)
                        while (true) {
                            val event = awaitPointerEvent()
                            if (!currentInputEnabled) {
                                break
                            }
                            val change = event.changes.firstOrNull { it.id == down.id }
                            if (change == null || !change.pressed) {
                                break
                            }
                            change.consume()
                            emitForPosition(change.position)
                        }
                    } finally {
                        knobNormX = 0f
                        knobNormY = 0f
                        isPressed = false
                        isRunDetent = false
                        currentOnStateChanged(TouchJoystickState.NEUTRAL)
                    }
                }
            },
    ) {
        val glassEnabled = LocalGlassEffectsEnabled.current
        val highContrast = LocalHighContrastEnabled.current
        val aeroPolicy = FrutigerAeroAccessibilityPolicy.from(
            look = look,
            glassEnabled = glassEnabled,
            highContrast = highContrast,
        )
        val isCyberpunk = look.radialHudChrome.useOctagonGeometry
        val useFrostedGlass = !recessed && look.surfaceTreatment == SurfaceTreatment.FROSTED && glassEnabled
        val isAeroGloss = !recessed && aeroPolicy.allowOrbGloss
        val isAquaPorcelain = !recessed && (
            look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN ||
                layout.navChrome == NavChrome.MAC_AQUA
            )
        val aeroGlossColors = remember(cs, lp) { resolveFrutigerAeroGlossColors(cs, lp) }
        val aquaPorcelainHighlight = if (lp.isLight) cs.surfaceContainerLowest else lp.specularHighlight
        val opaqueHudSurface = look.hudOverlaySurfaceAlpha >= 1f
        val contrastColors = resolveJoystickContrastColors(
            colorScheme = cs,
            extra = lp,
            isPressed = isPressed,
            isRunDetent = isRunDetent,
            opaqueBaseFill = opaqueHudSurface ||
                (
                    (
                        look.surfaceTreatment == SurfaceTreatment.FROSTED ||
                            look.surfaceTreatment == SurfaceTreatment.GLOSS ||
                            isAquaPorcelain
                        ) && !glassEnabled
                    ),
            look = look,
            recessed = recessed,
            glassEnabled = glassEnabled,
            highContrast = highContrast,
        )
        if (useFrostedGlass) {
            val frostedDiameter = diameter * 0.92f
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(frostedDiameter)
                    .clip(RoundedCornerShape(frostedDiameter / 2f))
                    .liquidGlassSurface(
                        tint = contrastColors.frostedBaseTint,
                        accent = cs.primary,
                        highlight = lp.specularHighlight,
                        cornerRadius = frostedDiameter / 2f,
                        isLight = lp.isLight,
                        refractionStrength = JOYSTICK_FROSTED_REFRACTION_STRENGTH,
                        glassEnabled = true,
                        borderColor = contrastColors.frostedOuterBorder,
                        drawRim = false,
                    )
                    .testTag("virtual_touch_joystick_frosted_backdrop"),
            )
        }
        val isPipBoy = layout.navChrome == NavChrome.PIP_BOY
        val isStargate = layout.navChrome == NavChrome.STARGATE_COMMAND
        val isArtDeco = look.radialHudChrome.perimeterStyle == RadialHudPerimeterStyle.ART_DECO_STEPPED
        val reducedMotion = rememberReducedMotionEnabled() || LocalLinkpointMotion.current.isMotionCollapsed
        val strokePx = with(density) { resolveVirtualJoystickBaseStrokeWidth(look).toPx() }
        val outerStrokeWidth = if (isRunDetent) strokePx * 2.2f else strokePx * 1.6f
        val pipBoyRunDashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(8f, 5f), 0f) }
        val pipBoyOuterHaloStroke = remember(outerStrokeWidth, strokePx) {
            Stroke(width = outerStrokeWidth + strokePx * 2.0f)
        }
        val pipBoyOuterBorderStroke = remember(outerStrokeWidth) {
            Stroke(width = outerStrokeWidth)
        }
        val pipBoyRunHaloStroke = remember(strokePx, pipBoyRunDashEffect) {
            Stroke(width = strokePx * 2.6f, pathEffect = pipBoyRunDashEffect)
        }
        val pipBoyRunStroke = remember(strokePx, pipBoyRunDashEffect) {
            Stroke(width = strokePx * 1.4f, pathEffect = pipBoyRunDashEffect)
        }
        val pipBoyKnobHaloStroke = remember(strokePx) { Stroke(width = strokePx * 3.4f) }
        val pipBoyKnobRingStroke = remember(strokePx) { Stroke(width = strokePx * 1.8f) }
        val stargateRunHaloStroke = remember(strokePx) { Stroke(width = strokePx * 2.4f) }
        val stargateRunStroke = remember(strokePx) { Stroke(width = strokePx * 1.25f) }
        val artDecoInnerHaloStroke = remember(strokePx) { Stroke(width = strokePx * 2.2f) }
        val artDecoInnerRuleStroke = remember(strokePx) { Stroke(width = (strokePx * 0.9f).coerceAtLeast(1f)) }
        val artDecoColors = remember(isArtDeco, cs, lp, isRunDetent, reducedMotion, highContrast) {
            if (isArtDeco) {
                resolveArtDecoRadialHudColors(
                    metallic = lp.metallic,
                    primary = cs.primary,
                    secondary = cs.secondary,
                    tertiary = cs.tertiary,
                    reticleHalo = lp.reticleHalo,
                    alternateHalo = cs.surface,
                    isRunDetent = isRunDetent,
                    reducedMotion = reducedMotion,
                    highContrast = highContrast,
                )
            } else {
                null
            }
        }
        val artDecoKnobColors = remember(isArtDeco, cs, lp, look, isPressed, isRunDetent, reducedMotion, highContrast) {
            if (isArtDeco) {
                resolveArtDecoJoystickKnobColors(
                    colorScheme = cs,
                    extra = lp,
                    look = look,
                    isPressed = isPressed,
                    isRunDetent = isRunDetent,
                    reducedMotion = reducedMotion,
                    highContrast = highContrast,
                )
            } else {
                null
            }
        }
        val stargateChevronColors = remember(isStargate, cs, lp, isRunDetent, highContrast) {
            if (isStargate) {
                resolveStargateRadialChevronColors(
                    primary = cs.primary,
                    secondary = cs.secondary,
                    tertiary = cs.tertiary,
                    reticleHalo = lp.reticleHalo,
                    isRunDetent = isRunDetent,
                    highContrast = highContrast,
                )
            } else {
                null
            }
        }
        val stargateKnobColors = remember(isStargate, cs, lp, look, isPressed, isRunDetent, highContrast) {
            if (isStargate) {
                resolveStargateJoystickKnobColors(
                    colorScheme = cs,
                    extra = lp,
                    look = look,
                    isPressed = isPressed,
                    isRunDetent = isRunDetent,
                    highContrast = highContrast,
                )
            } else {
                null
            }
        }
        val cyberpunkOctagonPath = remember { Path() }
        val pipBoyKnobAccentColor = when {
            isRunDetent -> cs.tertiary
            isPressed -> cs.primary
            else -> contrastColors.directionTick
        }
        val pipBoyKnobFillColor = remember(cs, look, isPressed, isRunDetent, highContrast) {
            resolvePipBoyJoystickKnobFillColor(
                colorScheme = cs,
                look = look,
                isPressed = isPressed,
                isRunDetent = isRunDetent,
                highContrast = highContrast,
            )
        }
        val pipBoyKnobHaloColor = remember(pipBoyKnobAccentColor, cs, lp, highContrast) {
            resolvePipBoyJoystickKnobHaloColor(
                knobAccentColor = pipBoyKnobAccentColor,
                colorScheme = cs,
                extra = lp,
                highContrast = highContrast,
            )
        }
        Canvas(modifier = Modifier.size(diameter)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val outerRadius = size.minDimension * 0.46f
            val runRingRadius = VirtualJoystickMath.runRingRadiusPx(maxRadiusPx)
            val colors = contrastColors
            val knobCenter = Offset(
                x = center.x + knobNormX * maxRadiusPx,
                y = center.y - knobNormY * maxRadiusPx,
            )
            val knobRadius = outerRadius * 0.40f

            if (isPipBoy) {
                drawPipBoyJoystickReticle(
                    center = center,
                    outerRadius = outerRadius,
                    runRingRadius = runRingRadius,
                    knobCenter = knobCenter,
                    knobRadius = knobRadius,
                    strokePx = strokePx,
                    colors = colors,
                    knobAccentColor = pipBoyKnobAccentColor,
                    knobFillColor = pipBoyKnobFillColor,
                    outerHaloStroke = pipBoyOuterHaloStroke,
                    outerBorderStroke = pipBoyOuterBorderStroke,
                    runDetentHaloStroke = pipBoyRunHaloStroke,
                    runDetentStroke = pipBoyRunStroke,
                    knobHaloStroke = pipBoyKnobHaloStroke,
                    knobRingStroke = pipBoyKnobRingStroke,
                    knobHaloColor = pipBoyKnobHaloColor,
                )
                return@Canvas
            }

            if (isStargate && stargateChevronColors != null && stargateKnobColors != null) {
                drawStargateJoystickReticle(
                    center = center,
                    outerRadius = outerRadius,
                    runRingRadius = runRingRadius,
                    knobCenter = knobCenter,
                    knobRadius = knobRadius,
                    strokePx = strokePx,
                    isPressed = isPressed,
                    isRunDetent = isRunDetent,
                    colors = colors,
                    chevronColors = stargateChevronColors,
                    knobColors = stargateKnobColors,
                    outerHaloStroke = pipBoyOuterHaloStroke,
                    outerBorderStroke = pipBoyOuterBorderStroke,
                    runDetentHaloStroke = stargateRunHaloStroke,
                    runDetentStroke = stargateRunStroke,
                    knobHaloStroke = pipBoyKnobHaloStroke,
                    knobRingStroke = pipBoyKnobRingStroke,
                )
                return@Canvas
            }

            if (isArtDeco && artDecoColors != null && artDecoKnobColors != null) {
                drawArtDecoJoystickReticle(
                    center = center,
                    outerRadius = outerRadius,
                    runRingRadius = runRingRadius,
                    knobCenter = knobCenter,
                    knobRadius = knobRadius,
                    strokePx = strokePx,
                    colors = colors,
                    artDecoColors = artDecoColors,
                    knobColors = artDecoKnobColors,
                    outerHaloStroke = pipBoyOuterHaloStroke,
                    outerBorderStroke = pipBoyOuterBorderStroke,
                    innerHaloStroke = artDecoInnerHaloStroke,
                    innerRuleStroke = artDecoInnerRuleStroke,
                    runDetentHaloStroke = stargateRunHaloStroke,
                    runDetentStroke = stargateRunStroke,
                )
                return@Canvas
            }

            if (isCyberpunk) {
                val knobBaseColor = when {
                    isRunDetent -> cs.tertiaryContainer
                    isPressed -> cs.primaryContainer
                    else -> cs.surfaceContainerHigh.copy(alpha = JOYSTICK_IDLE_KNOB_FILL_ALPHA)
                }
                val knobBorderColor = when {
                    isRunDetent -> cs.tertiary
                    isPressed -> cs.primary
                    else -> cs.outline
                }
                val knobHaloColor = ColorContrast.bestOnColor(
                    container = knobBorderColor,
                    preferred = lp.reticleHalo,
                    alternate = cs.surface,
                    minRatio = look.chromeFloor,
                )
                drawCyberpunkJoystickReticle(
                    center = center,
                    outerRadius = outerRadius,
                    runRingRadius = runRingRadius,
                    knobCenter = knobCenter,
                    knobRadius = knobRadius,
                    strokePx = strokePx,
                    outerStrokeWidth = outerStrokeWidth,
                    colors = colors,
                    knobBaseColor = knobBaseColor,
                    knobBorderColor = knobBorderColor,
                    knobHaloColor = knobHaloColor,
                    octagonPath = cyberpunkOctagonPath,
                )
                return@Canvas
            }

            // High-opacity themed base fill when not frosted; when frosted glass backdrop is active,
            // liquidGlassSurface owns the translucent fill while Canvas draws the dual-ring outer
            // halo + border for strong separation over bright/dark 3D scenes.
            if (!useFrostedGlass) {
                if (isAeroGloss) {
                    drawFrutigerAeroOrbGloss(
                        center = center,
                        radius = outerRadius,
                        base = colors.baseFill,
                        accent = aeroGlossColors.accent,
                        highlight = aeroGlossColors.highlight,
                        glassEnabled = aeroPolicy.allowOrbGloss,
                        drawBase = true,
                        drawRim = true,
                        drawOuterRim = false,
                        minRimRatio = aeroPolicy.chromeFloor,
                    )
                } else if (isAquaPorcelain) {
                    if (!glassEnabled) {
                        drawCircle(
                            color = colors.baseFill.copy(alpha = 1f),
                            radius = outerRadius,
                            center = center,
                        )
                    } else {
                        drawCircle(
                            color = colors.baseFill,
                            radius = outerRadius,
                            center = center,
                        )
                        drawCircle(
                            brush = Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0.0f to aquaPorcelainHighlight.copy(alpha = if (lp.isLight) 0.16f else 0.08f),
                                    0.28f to aquaPorcelainHighlight.copy(alpha = if (lp.isLight) 0.04f else 0.02f),
                                    0.55f to Color.Transparent,
                                    1.0f to cs.scrim.copy(alpha = if (lp.isLight) 0.04f else 0.08f),
                                ),
                                startY = center.y - outerRadius,
                                endY = center.y + outerRadius,
                            ),
                            radius = outerRadius,
                            center = center,
                        )
                        val insetPx = 1.dp.toPx()
                        if (outerRadius > insetPx * 2f) {
                            drawCircle(
                                color = aquaPorcelainHighlight.copy(alpha = if (lp.isLight) 0.55f else 0.22f),
                                radius = outerRadius - insetPx,
                                center = center,
                                style = Stroke(width = insetPx),
                            )
                        }
                    }
                } else {
                    drawCircle(
                        color = colors.baseFill,
                        radius = outerRadius,
                        center = center,
                    )
                }
            }
            drawCircle(
                color = if (useFrostedGlass) colors.frostedOuterHalo else colors.outerHalo,
                radius = outerRadius,
                center = center,
                style = Stroke(width = outerStrokeWidth + strokePx * 2.0f),
            )
            drawCircle(
                color = if (useFrostedGlass) colors.frostedOuterBorder else colors.outerBorder,
                radius = outerRadius,
                center = center,
                style = Stroke(width = outerStrokeWidth),
            )
            // Contrasting inner run-threshold guide ring with subtle halo
            drawCircle(
                color = colors.guideHalo,
                radius = runRingRadius,
                center = center,
                style = Stroke(width = strokePx * 2.4f),
            )
            drawCircle(
                color = colors.runGuideRing,
                radius = runRingRadius,
                center = center,
                style = Stroke(width = strokePx * 1.25f),
            )
            // Crosshair direction ticks with contrasting outer halo
            val tickInner = outerRadius * 0.72f
            val tickOuter = outerRadius * 0.88f
            val tickHaloWidth = strokePx * 3.0f
            val tickWidth = strokePx * 1.6f
            val tickSegments = arrayOf(
                Offset(center.x, center.y - tickInner) to Offset(center.x, center.y - tickOuter),
                Offset(center.x, center.y + tickInner) to Offset(center.x, center.y + tickOuter),
                Offset(center.x - tickInner, center.y) to Offset(center.x - tickOuter, center.y),
                Offset(center.x + tickInner, center.y) to Offset(center.x + tickOuter, center.y),
            )
            for ((start, end) in tickSegments) {
                drawLine(colors.tickHalo, start, end, strokeWidth = tickHaloWidth)
                drawLine(colors.directionTick, start, end, strokeWidth = tickWidth)
            }

            // Thumbstick knob
            val knobBaseColor = when {
                isRunDetent -> cs.tertiaryContainer

                isPressed -> cs.primaryContainer

                else -> resolveJoystickIdleKnobFillColor(
                    colorScheme = cs,
                    look = look,
                    opaqueFallback = (look.surfaceTreatment == SurfaceTreatment.FROSTED || look.surfaceTreatment == SurfaceTreatment.GLOSS || isAquaPorcelain) && !glassEnabled,
                )
            }
            if (isAeroGloss) {
                drawFrutigerAeroOrbGloss(
                    center = knobCenter,
                    radius = knobRadius,
                    base = knobBaseColor,
                    accent = colors.knobBorderColor,
                    highlight = aeroGlossColors.highlight,
                    glassEnabled = aeroPolicy.allowOrbGloss,
                    borderColor = colors.knobBorderColor,
                    borderWidthPx = strokePx * 1.8f,
                    drawBase = true,
                    drawRim = true,
                    drawOuterRim = true,
                    minRimRatio = aeroPolicy.chromeFloor,
                )
            } else if (isAquaPorcelain) {
                val aquaPolicy = MacAquaAccessibilityPolicy.from(look, glassEnabled = glassEnabled)
                val aquaKnobGel = resolveMacAquaGelStyle(
                    containerColor = knobBaseColor,
                    primary = if (isRunDetent) cs.tertiary else cs.primary,
                    scrim = cs.scrim,
                    specularHighlight = lp.specularHighlight,
                    foreground = colors.knobCenterDot,
                    minContrastRatio = aquaPolicy.chromeFloor,
                    pressed = isPressed || isRunDetent,
                    allowSpecular = aquaPolicy.allowGelSpecular,
                )
                drawMacAquaGelOrb(
                    center = knobCenter,
                    radius = knobRadius,
                    base = aquaKnobGel.base,
                    highlight = aquaKnobGel.highlight,
                    glassEnabled = aquaPolicy.allowGelSpecular,
                    borderColor = colors.knobBorderColor,
                    borderWidthPx = strokePx * 1.8f,
                    drawBase = true,
                    drawRim = true,
                )
            } else {
                drawCircle(
                    color = knobBaseColor,
                    radius = knobRadius,
                    center = knobCenter,
                )
                drawCircle(
                    color = colors.knobBorderColor,
                    radius = knobRadius,
                    center = knobCenter,
                    style = Stroke(width = strokePx * 1.8f),
                )
            }
            drawCircle(
                color = colors.knobCenterDot,
                radius = knobRadius * 0.24f,
                center = knobCenter,
            )
        }
    }
}

const val JOYSTICK_BASE_FILL_IDLE_ALPHA: Float = 0.80f

/**
 * Resolves the focus/D-pad capture ring shape for [VirtualTouchJoystick]: [ResolvedLook.buttonShape]
 * under Cyberpunk octagon geometry (`radialHudChrome.useOctagonGeometry`), Terminal
 * ([NavChrome.BOTTOM_TERMINAL]), Art Deco ([NavChrome.LEFT_RAIL]), and Brutalist chrome
 * ([NavChrome.BRUTALIST] or [ChromeProfile.BRUTALIST]), and [CircleShape] for all other layout
 * packs.
 */
fun resolveJoystickCaptureShape(look: ResolvedLook): Shape = if (
    look.radialHudChrome.useOctagonGeometry ||
    look.navChrome == NavChrome.BOTTOM_TERMINAL ||
    look.navChrome == NavChrome.LEFT_RAIL ||
    look.navChrome == NavChrome.BRUTALIST ||
    look.chromeProfile == ChromeProfile.BRUTALIST
) {
    look.buttonShape
} else {
    CircleShape
}

/**
 * Resolves the idle thumbstick knob fill color for [VirtualTouchJoystick], enforcing opaque `1.0f`
 * alpha whenever [ResolvedLook.hudOverlaySurfaceAlpha] is opaque (`>= 1.0f`) or [opaqueFallback]
 * is enabled (e.g. reduced-effects Aero/Aqua).
 */
fun resolveJoystickIdleKnobFillColor(
    colorScheme: ColorScheme,
    look: ResolvedLook,
    opaqueFallback: Boolean = false,
): Color = if (look.hudOverlaySurfaceAlpha >= 1f || opaqueFallback) {
    colorScheme.surfaceContainerHigh.copy(alpha = 1f)
} else {
    colorScheme.surfaceContainerHigh.copy(alpha = JOYSTICK_IDLE_KNOB_FILL_ALPHA)
}

const val PIP_BOY_JOYSTICK_IDLE_KNOB_FILL_ALPHA: Float = 0.72f

/**
 * Resolves the Pip-Boy thumbstick knob fill color for idle, pressed, and run-detent states.
 *
 * Enforces opaque `1.0f` alpha whenever [ResolvedLook.hudOverlaySurfaceAlpha] is opaque
 * (`>= 1.0f`), [highContrast] is enabled, or [opaqueFallback] is requested, compositing active
 * subtle container tints over `colorScheme.background` so overhanging knobs stay legible over
 * bright or dark 3D scenes.
 */
fun resolvePipBoyJoystickKnobFillColor(
    colorScheme: ColorScheme,
    look: ResolvedLook,
    isPressed: Boolean,
    isRunDetent: Boolean,
    highContrast: Boolean = look.highContrast,
    opaqueFallback: Boolean = false,
): Color {
    val forceOpaque = look.hudOverlaySurfaceAlpha >= 1f || highContrast || opaqueFallback
    val opaqueBg = colorScheme.background.copy(alpha = 1f)
    return when {
        isRunDetent -> {
            val tint = colorScheme.subtleContainerTint(ContainerTone.TERTIARY, highContrast = highContrast)
            val composited = ColorContrast.compositeOver(tint, opaqueBg)
            if (forceOpaque) composited else composited.copy(alpha = PIP_BOY_JOYSTICK_IDLE_KNOB_FILL_ALPHA)
        }

        isPressed -> {
            val tint = colorScheme.subtleContainerTint(ContainerTone.PRIMARY, highContrast = highContrast)
            val composited = ColorContrast.compositeOver(tint, opaqueBg)
            if (forceOpaque) composited else composited.copy(alpha = PIP_BOY_JOYSTICK_IDLE_KNOB_FILL_ALPHA)
        }

        else -> {
            if (forceOpaque) opaqueBg else opaqueBg.copy(alpha = PIP_BOY_JOYSTICK_IDLE_KNOB_FILL_ALPHA)
        }
    }
}

/**
 * Resolves the contrasting halo color drawn behind the Pip-Boy thumbstick knob ring, crosshair
 * arms, and center pip so overhanging reticle strokes maintain [ColorContrast.chromeFloor]
 * (`3.0:1` standard, `4.5:1` High Contrast) over bright and dark 3D viewport pixels.
 */
fun resolvePipBoyJoystickKnobHaloColor(
    knobAccentColor: Color,
    colorScheme: ColorScheme,
    extra: LinkpointColors,
    highContrast: Boolean,
): Color = ColorContrast.bestOnColor(
    container = knobAccentColor,
    preferred = extra.reticleHalo,
    alternate = colorScheme.surface,
    minRatio = ColorContrast.chromeFloor(highContrast),
)
const val JOYSTICK_BASE_FILL_PRESSED_ALPHA: Float = 0.88f
const val JOYSTICK_FROSTED_BASE_ALPHA: Float = 0.72f
const val JOYSTICK_FROSTED_REFRACTION_STRENGTH: Float = 0.85f
const val JOYSTICK_IDLE_KNOB_FILL_ALPHA: Float = 0.94f
const val JOYSTICK_RUN_GUIDE_IDLE_ALPHA: Float = 1.0f
const val JOYSTICK_RUN_GUIDE_ACTIVE_ALPHA: Float = 1.0f
const val JOYSTICK_DIRECTION_TICK_ALPHA: Float = 1.0f

/**
 * Resolves [VirtualTouchJoystick] ring, halo, knob rim, and tick colors so the dual-ring pattern
 * maintains at least [ColorContrast.chromeFloor] (`3.0:1` WCAG AA, `4.5:1` High-Contrast) non-text
 * contrast over both pure black and pure white 3D scenes.
 */
fun resolveJoystickContrastColors(
    colorScheme: ColorScheme,
    extra: LinkpointColors,
    isPressed: Boolean,
    isRunDetent: Boolean,
    opaqueBaseFill: Boolean = false,
    look: ResolvedLook? = null,
    recessed: Boolean = false,
    glassEnabled: Boolean = true,
    highContrast: Boolean = look?.highContrast ?: false,
): JoystickContrastColors {
    val effectiveGlassEnabled = glassEnabled && !opaqueBaseFill
    val aeroPolicy = look?.let {
        FrutigerAeroAccessibilityPolicy.from(
            look = it,
            glassEnabled = effectiveGlassEnabled,
            highContrast = highContrast,
        )
    }
    val chromeFloor = aeroPolicy?.chromeFloor ?: ColorContrast.chromeFloor(highContrast)
    val allowAeroOrbGloss = !recessed && (aeroPolicy?.allowOrbGloss == true)
    val aeroHighlight = if (allowAeroOrbGloss) {
        resolveFrutigerAeroGlossColors(colorScheme, extra).highlight
    } else {
        null
    }
    val baseFill = if (recessed && look != null) {
        colorScheme.hudRecessedOverlaySurface(look, glassEnabled = glassEnabled)
    } else {
        colorScheme.surface.copy(
            alpha = when {
                opaqueBaseFill ||
                    (look != null && look.hudOverlaySurfaceAlpha >= 1f) ||
                    (aeroPolicy != null && look.surfaceTreatment == SurfaceTreatment.GLOSS && aeroPolicy.forceOpaqueContainer) -> 1f

                isPressed -> JOYSTICK_BASE_FILL_PRESSED_ALPHA

                else -> JOYSTICK_BASE_FILL_IDLE_ALPHA
            },
        )
    }
    val frostedBaseTint = ColorContrast.resolveLiquidGlassTint(
        baseTint = baseFill,
        alpha = JOYSTICK_FROSTED_BASE_ALPHA,
        highlight = extra.specularHighlight,
        isLight = extra.isLight,
        refractionStrength = JOYSTICK_FROSTED_REFRACTION_STRENGTH,
    )
    val frostedEnvelope = ColorContrast.liquidGlassCompositeEnvelope(
        tint = frostedBaseTint,
        highlight = extra.specularHighlight,
        isLight = extra.isLight,
        refractionStrength = JOYSTICK_FROSTED_REFRACTION_STRENGTH,
    )
    val outerBorder = when {
        recessed && look != null && isRunDetent -> colorScheme.hudRecessedOverlayBorderColor(
            look = look,
            baseColor = colorScheme.tertiary,
            surfaceBackground = baseFill,
        )

        recessed && look != null && isPressed -> colorScheme.hudRecessedOverlayBorderColor(
            look = look,
            baseColor = colorScheme.primary,
            surfaceBackground = baseFill,
        )

        recessed && look != null -> colorScheme.hudRecessedOverlayBorderColor(
            look = look,
            surfaceBackground = baseFill,
        )

        isRunDetent -> colorScheme.tertiary

        isPressed -> colorScheme.primary

        else -> extra.trackOutline
    }
    val outerHalo = ColorContrast.bestOnColor(
        container = outerBorder,
        preferred = extra.reticleHalo,
        alternate = colorScheme.surface,
        minRatio = chromeFloor,
    )
    val frostedOuterBorder = ColorContrast.ensureMinContrastAgainstAll(
        fg = outerBorder,
        backgrounds = frostedEnvelope,
        minRatio = chromeFloor,
    )
    val frostedOuterHalo = ColorContrast.bestOnColor(
        container = frostedOuterBorder,
        preferred = extra.reticleHalo,
        alternate = colorScheme.surface,
        minRatio = chromeFloor,
    )
    val runGuideBase = if (isRunDetent) colorScheme.tertiary else extra.trackOutline
    val runGuideRing = runGuideBase.copy(
        alpha = if (isRunDetent) JOYSTICK_RUN_GUIDE_ACTIVE_ALPHA else JOYSTICK_RUN_GUIDE_IDLE_ALPHA,
    )
    val guideHalo = ColorContrast.bestOnColor(
        container = runGuideBase,
        preferred = extra.reticleHalo,
        alternate = colorScheme.surface,
        minRatio = chromeFloor,
    )
    val directionTick = colorScheme.onSurface.copy(alpha = JOYSTICK_DIRECTION_TICK_ALPHA)
    val tickHalo = ColorContrast.bestOnColor(
        container = colorScheme.onSurface,
        preferred = extra.reticleHalo,
        alternate = colorScheme.surface,
        minRatio = chromeFloor,
    )
    val rawKnobFill = when {
        isRunDetent -> colorScheme.tertiaryContainer

        isPressed -> colorScheme.primaryContainer

        look != null -> resolveJoystickIdleKnobFillColor(
            colorScheme = colorScheme,
            look = look,
            opaqueFallback = (
                look.surfaceTreatment == SurfaceTreatment.FROSTED ||
                    look.surfaceTreatment == SurfaceTreatment.GLOSS ||
                    look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN
                ) && !effectiveGlassEnabled,
        )

        opaqueBaseFill -> colorScheme.surfaceContainerHigh.copy(alpha = 1f)

        else -> colorScheme.surfaceContainerHigh.copy(alpha = JOYSTICK_IDLE_KNOB_FILL_ALPHA)
    }
    val rawKnobBorder = when {
        isRunDetent -> colorScheme.tertiary
        isPressed -> colorScheme.primary
        look?.chromeProfile == ChromeProfile.TERMINAL_CRT -> look.wireframeInactiveBorderColor(colorScheme)
        else -> colorScheme.outline
    }
    val knobBorderColor = ColorContrast.ensureMinContrastAgainstAll(
        fg = rawKnobBorder,
        backgrounds = listOf(rawKnobFill.copy(alpha = 1f), baseFill.copy(alpha = 1f)),
        minRatio = chromeFloor,
    )
    val isAquaPorcelain = !recessed && look?.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN
    val knobCenterDot = if (isAquaPorcelain) {
        val aquaPolicy = MacAquaAccessibilityPolicy.from(look, glassEnabled = !opaqueBaseFill)
        val rawKnobBase = when {
            isRunDetent -> colorScheme.tertiaryContainer
            isPressed -> colorScheme.primaryContainer
            aquaPolicy.forceOpaqueContainer -> colorScheme.surfaceContainerHigh.copy(alpha = 1f)
            else -> colorScheme.surfaceContainerHigh.copy(alpha = JOYSTICK_IDLE_KNOB_FILL_ALPHA)
        }
        val preferredDot = when {
            isRunDetent -> colorScheme.tertiary
            isPressed -> colorScheme.primary
            else -> colorScheme.onSurfaceVariant
        }
        val aquaKnobGel = resolveMacAquaGelStyle(
            containerColor = rawKnobBase,
            primary = if (isRunDetent) colorScheme.tertiary else colorScheme.primary,
            scrim = colorScheme.scrim,
            specularHighlight = extra.specularHighlight,
            foreground = preferredDot,
            minContrastRatio = aquaPolicy.chromeFloor,
            pressed = isPressed || isRunDetent,
            allowSpecular = aquaPolicy.allowGelSpecular,
        )
        val knobBackgrounds = buildList {
            add(aquaKnobGel.base.copy(alpha = 1f))
            if (aquaPolicy.allowGelSpecular) {
                add(aquaKnobGel.specularPeakSurface)
                if (aquaKnobGel.base.alpha < 1f) {
                    add(ColorContrast.compositeOver(aquaKnobGel.base, ColorContrast.BLACK))
                    add(ColorContrast.compositeOver(aquaKnobGel.base, ColorContrast.WHITE))
                }
            }
        }
        ColorContrast.ensureMinContrastAgainstAll(
            fg = preferredDot,
            backgrounds = knobBackgrounds,
            minRatio = aquaPolicy.chromeFloor,
        )
    } else {
        when {
            isRunDetent -> {
                val backgrounds = buildList {
                    add(colorScheme.tertiaryContainer.copy(alpha = 1f))
                    if (aeroHighlight != null) {
                        add(ColorContrast.aeroGlossCompositedSurface(colorScheme.tertiaryContainer, aeroHighlight))
                    }
                }
                ColorContrast.ensureMinContrastAgainstAll(
                    fg = colorScheme.tertiary,
                    backgrounds = backgrounds,
                    minRatio = chromeFloor,
                )
            }

            isPressed -> {
                val backgrounds = buildList {
                    add(colorScheme.primaryContainer.copy(alpha = 1f))
                    if (aeroHighlight != null) {
                        add(ColorContrast.aeroGlossCompositedSurface(colorScheme.primaryContainer, aeroHighlight))
                    }
                }
                ColorContrast.ensureMinContrastAgainstAll(
                    fg = colorScheme.primary,
                    backgrounds = backgrounds,
                    minRatio = chromeFloor,
                )
            }

            else -> {
                val opaqueIdleKnob = colorScheme.surfaceContainerHigh.copy(alpha = 1f)
                val idleKnobBackgrounds = buildList {
                    if (rawKnobFill.alpha < 1f) {
                        frostedEnvelope.forEach { bg ->
                            add(ColorContrast.compositeOver(rawKnobFill, bg))
                        }
                    }
                    add(opaqueIdleKnob)
                    if (aeroHighlight != null) {
                        add(ColorContrast.aeroGlossCompositedSurface(opaqueIdleKnob, aeroHighlight))
                    }
                }
                ColorContrast.ensureMinContrastAgainstAll(
                    fg = colorScheme.onSurfaceVariant,
                    backgrounds = idleKnobBackgrounds,
                    minRatio = chromeFloor,
                )
            }
        }
    }
    return JoystickContrastColors(
        baseFill = baseFill,
        frostedBaseTint = frostedBaseTint,
        outerBorder = outerBorder,
        outerHalo = outerHalo,
        frostedOuterBorder = frostedOuterBorder,
        frostedOuterHalo = frostedOuterHalo,
        runGuideRing = runGuideRing,
        guideHalo = guideHalo,
        directionTick = directionTick,
        tickHalo = tickHalo,
        knobBorderColor = knobBorderColor,
        knobCenterDot = knobCenterDot,
    )
}

fun resolveVirtualJoystickBaseStrokeWidth(look: ResolvedLook): Dp = look.controlBorderWidth

fun DrawScope.drawCyberpunkJoystickReticle(
    center: Offset,
    outerRadius: Float,
    runRingRadius: Float,
    knobCenter: Offset,
    knobRadius: Float,
    strokePx: Float,
    outerStrokeWidth: Float,
    colors: JoystickContrastColors,
    knobBaseColor: Color,
    knobBorderColor: Color,
    knobHaloColor: Color,
    octagonPath: Path,
) {
    populateCyberpunkOctagonPath(
        center = center,
        radius = outerRadius,
        target = octagonPath,
    )
    drawPath(
        path = octagonPath,
        color = colors.baseFill,
    )
    drawCyberpunkOctagonWireframe(
        center = center,
        radius = outerRadius,
        strokeColor = colors.outerBorder,
        haloColor = colors.outerHalo,
        strokeWidthPx = outerStrokeWidth,
        haloPadPx = strokePx * 2.0f,
        cap = StrokeCap.Square,
    )
    drawCyberpunkCircularRunDetentGuide(
        center = center,
        radius = runRingRadius,
        strokeColor = colors.runGuideRing,
        haloColor = colors.guideHalo,
        strokeWidthPx = strokePx * 1.25f,
        haloPadPx = strokePx * 1.4f,
    )
    val tickInner = outerRadius * 0.72f
    val tickOuter = outerRadius * 0.88f
    val tickWidth = strokePx * 1.6f
    val tickHaloPad = strokePx * 1.4f
    drawCyberpunkDualHaloLine(
        start = Offset(center.x, center.y - tickInner),
        end = Offset(center.x, center.y - tickOuter),
        strokeColor = colors.directionTick,
        haloColor = colors.tickHalo,
        strokeWidthPx = tickWidth,
        haloPadPx = tickHaloPad,
        cap = StrokeCap.Square,
    )
    drawCyberpunkDualHaloLine(
        start = Offset(center.x, center.y + tickInner),
        end = Offset(center.x, center.y + tickOuter),
        strokeColor = colors.directionTick,
        haloColor = colors.tickHalo,
        strokeWidthPx = tickWidth,
        haloPadPx = tickHaloPad,
        cap = StrokeCap.Square,
    )
    drawCyberpunkDualHaloLine(
        start = Offset(center.x - tickInner, center.y),
        end = Offset(center.x - tickOuter, center.y),
        strokeColor = colors.directionTick,
        haloColor = colors.tickHalo,
        strokeWidthPx = tickWidth,
        haloPadPx = tickHaloPad,
        cap = StrokeCap.Square,
    )
    drawCyberpunkDualHaloLine(
        start = Offset(center.x + tickInner, center.y),
        end = Offset(center.x + tickOuter, center.y),
        strokeColor = colors.directionTick,
        haloColor = colors.tickHalo,
        strokeWidthPx = tickWidth,
        haloPadPx = tickHaloPad,
        cap = StrokeCap.Square,
    )
    populateCyberpunkOctagonPath(
        center = knobCenter,
        radius = knobRadius,
        target = octagonPath,
    )
    drawPath(
        path = octagonPath,
        color = knobBaseColor,
    )
    drawCyberpunkOctagonWireframe(
        center = knobCenter,
        radius = knobRadius,
        strokeColor = knobBorderColor,
        haloColor = knobHaloColor,
        strokeWidthPx = strokePx * 1.8f,
        haloPadPx = strokePx * 1.6f,
        cap = StrokeCap.Square,
    )
    drawCyberpunkDiamondDot(
        center = knobCenter,
        radius = knobRadius * 0.24f,
        fillColor = colors.knobCenterDot,
    )
}
