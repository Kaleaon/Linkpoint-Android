package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LocalFocusRingShape
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook

/**
 * Shared accessible press-and-hold action button supporting:
 * 1. Touch press-and-hold (`pointerInput` down -> up/cancel with guaranteed release).
 * 2. Keyboard and D-pad press-and-hold (`focusable`, `onKeyEvent` on Enter/NumPadEnter/Space/D-pad Center,
 *    and automatic release on focus loss or composition disposal).
 * 3. Assistive activation (`semantics(mergeDescendants = true)` with `Role.Button`, `contentDescription`,
 *    `stateDescription`, and `onClick` fallback for TalkBack and single-switch users).
 * 4. Contrast-verified visible keyboard focus indicator using [LocalLinkpointLook] and [LocalLinkpointLayout].
 */
@Composable
fun ThemedHoldActionButton(
    active: Boolean,
    onHoldStart: () -> Unit,
    onHoldEnd: () -> Unit,
    onAccessibleActivate: () -> Unit,
    contentDescription: String,
    stateDescription: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = LocalLinkpointLook.current.chipShape,
    containerColor: Color = if (active) {
        LocalLinkpointLook.current.primaryButtonContainer
    } else {
        LocalLinkpointLook.current.tonalButtonContainer
    },
    contentColor: Color = if (active) {
        LocalLinkpointLook.current.primaryButtonContent
    } else {
        LocalLinkpointLook.current.tonalButtonContent
    },
    border: BorderStroke? = null,
    separatorBorder: BorderStroke? = null,
    tonalElevation: Dp = 0.dp,
    shadowElevation: Dp = 0.dp,
    pointerInputKey: Any? = Unit,
    clickLabel: String = contentDescription,
    playInteractionSound: Boolean = true,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val look = LocalLinkpointLook.current
    val performUiAudio = rememberUiAudioPerformer()
    val resolvedInteractionSource = interactionSource ?: remember { MutableInteractionSource() }
    var keyboardHeld by remember { mutableStateOf(false) }
    var pointerHeld by remember { mutableStateOf(false) }

    val currentActive by rememberUpdatedState(active)
    val currentEnabled by rememberUpdatedState(enabled)
    val currentPlayInteractionSound by rememberUpdatedState(playInteractionSound)
    val currentPerformUiAudio by rememberUpdatedState(performUiAudio)
    val currentOnHoldStart by rememberUpdatedState(onHoldStart)
    val currentOnHoldEnd by rememberUpdatedState(onHoldEnd)
    val currentOnAccessibleActivate by rememberUpdatedState(onAccessibleActivate)

    DisposableEffect(Unit) {
        onDispose {
            if (keyboardHeld || pointerHeld || currentActive) {
                keyboardHeld = false
                pointerHeld = false
                currentOnHoldEnd()
            }
        }
    }

    val resolvedTonalElevation = resolveThemedSurfaceTonalElevation(
        look = look,
        styleElevation = 0.dp,
        tonalElevation = tonalElevation,
        useShaderBackdrop = false,
    )
    val resolvedShadowElevation = resolveThemedSurfaceShadowElevation(
        look = look,
        styleElevation = 0.dp,
        shadowElevation = shadowElevation,
        useShaderBackdrop = false,
    )

    val useDualRingBorder = enabled && border != null && separatorBorder != null
    val dualRingBorderModifier = if (useDualRingBorder) {
        // Modifier.border draws after drawContent(), so the outer stroke comes first in the
        // chain and paints over the outer half of the wider inner separator stroke.
        Modifier
            .themedBorder(
                border = border,
                shape = shape,
                enforceContrast = false,
            )
            .themedBorder(
                border = separatorBorder,
                shape = shape,
                enforceContrast = false,
            )
    } else {
        Modifier
    }

    CompositionLocalProvider(LocalFocusRingShape provides shape) {
        ThemedSurface(
            role = ThemedSurfaceRole.TILE,
            shape = shape,
            containerColor = containerColor,
            contentColor = contentColor,
            border = if (useDualRingBorder) null else border,
            useDefaultBorder = false,
            allowBorderlessInBrutalist = useDualRingBorder,
            tonalElevation = resolvedTonalElevation,
            shadowElevation = resolvedShadowElevation,
            bevelRaised = !(active || pointerHeld || keyboardHeld),
            enabled = enabled,
            modifier = modifier
                .defaultMinSize(
                    minWidth = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                    minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                )
                .then(dualRingBorderModifier)
                .themedInteractiveState(
                    interactionSource = resolvedInteractionSource,
                    enabled = enabled,
                    shape = shape,
                )
                .indication(interactionSource = resolvedInteractionSource, indication = LocalIndication.current)
                .onFocusChanged { focusState ->
                    HoldActionAccessibility.handleFocusChanged(
                        isFocused = focusState.isFocused,
                        keyboardHeld = keyboardHeld,
                        onRelease = {
                            keyboardHeld = false
                            currentOnHoldEnd()
                        },
                    )
                }
                .focusable(enabled = enabled, interactionSource = resolvedInteractionSource)
                .onKeyEvent { event ->
                    if (!currentEnabled) {
                        false
                    } else {
                        HoldActionAccessibility.handleHoldKeyEvent(
                            key = event.key,
                            type = event.type,
                            active = keyboardHeld,
                            onHoldStart = {
                                keyboardHeld = true
                                if (currentPlayInteractionSound) {
                                    currentPerformUiAudio(UiInteractionSound.BUTTON_TAP)
                                }
                                currentOnHoldStart()
                            },
                            onHoldEnd = {
                                keyboardHeld = false
                                currentOnHoldEnd()
                            },
                        )
                    }
                }
                .semantics(
                    mergeDescendants = true,
                    properties = HoldActionAccessibility.buildHoldActionSemantics(
                        contentDescription = contentDescription,
                        stateDescription = stateDescription,
                        onAccessibleActivate = {
                            if (currentEnabled) {
                                if (currentPlayInteractionSound) {
                                    currentPerformUiAudio(UiInteractionSound.BUTTON_TAP)
                                }
                                currentOnAccessibleActivate()
                            }
                        },
                        clickLabel = clickLabel,
                    ),
                )
                .pointerInput(pointerInputKey, resolvedInteractionSource) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        if (!currentEnabled) return@awaitEachGesture
                        val press = PressInteraction.Press(down.position)
                        resolvedInteractionSource.tryEmit(press)
                        pointerHeld = true
                        if (currentPlayInteractionSound) {
                            currentPerformUiAudio(UiInteractionSound.BUTTON_TAP)
                        }
                        currentOnHoldStart()
                        var releasedNormally = false
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                val cancelled = change.isConsumed
                                change.consume()
                                if (cancelled) {
                                    break
                                }
                                if (!change.pressed) {
                                    releasedNormally = event.type == PointerEventType.Release
                                    break
                                }
                            }
                        } finally {
                            pointerHeld = false
                            resolvedInteractionSource.tryEmit(
                                if (releasedNormally) {
                                    PressInteraction.Release(press)
                                } else {
                                    PressInteraction.Cancel(press)
                                },
                            )
                            currentOnHoldEnd()
                        }
                    }
                },
        ) {
            Box(
                contentAlignment = Alignment.Center,
                content = content,
            )
        }
    }
}
