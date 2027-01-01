package app.linkpoint.viewer.ui.components

import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.Indication
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.linkpoint.viewer.audio.SoundPreviewController
import app.linkpoint.viewer.theme.LocalLinkpointLook
import kotlinx.coroutines.CancellationException

/**
 * CompositionLocal providing the centralized, layout-pack-aware UI interaction audio dispatcher.
 * Defaults to a no-op lambda in previews and unit tests without a [app.linkpoint.viewer.ViewerHost].
 */
val LocalUiAudioFeedback = staticCompositionLocalOf<(UiInteractionSound) -> Unit> { {} }

/**
 * Returns the active UI audio feedback dispatcher from [LocalUiAudioFeedback].
 */
@Composable
fun rememberUiAudioPerformer(): (UiInteractionSound) -> Unit = LocalUiAudioFeedback.current

/**
 * Convenience helpers for dispatching semantic UI interaction cues.
 */
object LinkpointUiAudio {
    fun performToggle(
        performAudio: (UiInteractionSound) -> Unit,
        checked: Boolean,
    ) {
        performAudio(if (checked) UiInteractionSound.TOGGLE_ON else UiInteractionSound.TOGGLE_OFF)
    }
}

/**
 * Audio-aware [clickable] modifier that reads [LocalUiAudioFeedback] and dispatches [sound]
 * (defaulting to [UiInteractionSound.BUTTON_TAP]) and optional [hapticEffect] (via
 * [rememberHapticPerformer]) before invoking [onClick] when [enabled] is `true`. Pass
 * `sound = null` to keep an interaction quiet (for example when re-selecting an already active
 * tab).
 */
@Composable
fun Modifier.audioClickable(
    enabled: Boolean = true,
    onClickLabel: String? = null,
    role: Role? = null,
    sound: UiInteractionSound? = UiInteractionSound.BUTTON_TAP,
    hapticEffect: HapticEffect? = null,
    onClick: () -> Unit,
): Modifier {
    val performUiAudio = LocalUiAudioFeedback.current
    val performHaptic = rememberHapticPerformer()
    // ui-audio-primitive: Modifier.audioClickable delegates to Compose clickable with UI audio
    return this.clickable(
        enabled = enabled,
        onClickLabel = onClickLabel,
        role = role,
        onClick = {
            if (sound != null) {
                performUiAudio(sound)
            }
            if (hapticEffect != null) {
                performHaptic(hapticEffect)
            }
            onClick()
        },
    )
}

/**
 * Audio-aware [clickable] modifier overload accepting explicit [interactionSource] and
 * [indication] (for controls with custom ripples, focus rings, or suppressed indications).
 */
@Composable
fun Modifier.audioClickable(
    interactionSource: MutableInteractionSource?,
    indication: Indication?,
    enabled: Boolean = true,
    onClickLabel: String? = null,
    role: Role? = null,
    sound: UiInteractionSound? = UiInteractionSound.BUTTON_TAP,
    hapticEffect: HapticEffect? = null,
    onClick: () -> Unit,
): Modifier {
    val performUiAudio = LocalUiAudioFeedback.current
    val performHaptic = rememberHapticPerformer()
    // ui-audio-primitive: Modifier.audioClickable overload delegates to Compose clickable with UI audio
    return this.clickable(
        interactionSource = interactionSource,
        indication = indication,
        enabled = enabled,
        onClickLabel = onClickLabel,
        role = role,
        onClick = {
            if (sound != null) {
                performUiAudio(sound)
            }
            if (hapticEffect != null) {
                performHaptic(hapticEffect)
            }
            onClick()
        },
    )
}

/**
 * Audio-aware [combinedClickable] modifier that reads [LocalUiAudioFeedback] and dispatches
 * [sound] on click/double-click and [longClickSound] (defaulting to [sound]) on long-click when
 * [enabled] is `true`.
 *
 * Enforces WCAG 2.2 SC 4.1.2 and SC 2.1.1 metadata at the call site:
 * - [role] defaults to [Role.Button] and is non-null.
 * - [onClickLabel] is required and must be non-blank.
 * - [onLongClickLabel] must be non-null and non-blank whenever [onLongClick] is provided, and
 *   registers a matching [CustomAccessibilityAction] so TalkBack and keyboard users can invoke
 *   the secondary action without a timed touch gesture.
 * - When [enabled] is `true`, [enableLongClickKeypadShortcut] and [keypadLongClickShortcutEnabled]
 *   are `true`, and [onLongClick] is non-null, unmodified [KeyEventType.KeyDown] events for
 *   [Key.Menu] and [Key.SoftLeft] invoke the wrapped long-click handler (including
 *   [longClickSound]) so hardware keypad and D-pad users can trigger the secondary action without
 *   touch long-press. Pass `enableLongClickKeypadShortcut = false` or
 *   `keypadLongClickShortcutEnabled = false` if a specific caller must reserve [Key.Menu] or
 *   [Key.SoftLeft] for a parent handler (and provide an explicit focusable companion control).
 * - Preserves `onLongClick = null` so drag-and-drop gestures and parent key handlers are not
 *   intercepted when no long-click handler is provided.
 */
@Composable
fun Modifier.audioCombinedClickable(
    onClickLabel: String,
    enabled: Boolean = true,
    role: Role = Role.Button,
    onLongClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    onDoubleClick: (() -> Unit)? = null,
    hapticFeedbackEnabled: Boolean = true,
    sound: UiInteractionSound? = UiInteractionSound.BUTTON_TAP,
    longClickSound: UiInteractionSound? = sound,
    hapticEffect: HapticEffect? = null,
    interactionSource: MutableInteractionSource? = null,
    indication: Indication? = null,
    enableLongClickKeypadShortcut: Boolean = true,
    keypadLongClickShortcutEnabled: Boolean = true,
    onClick: () -> Unit,
): Modifier {
    require(onClickLabel.isNotBlank()) {
        "Modifier.audioCombinedClickable requires a non-blank onClickLabel."
    }
    if (onLongClick != null) {
        require(!onLongClickLabel.isNullOrBlank()) {
            "Modifier.audioCombinedClickable requires a non-blank onLongClickLabel when onLongClick is provided."
        }
    }
    val performUiAudio = LocalUiAudioFeedback.current
    val performHaptic = rememberHapticPerformer()
    val hapticsEnabled = LocalHapticsEnabled.current
    val wrappedLongClick: (() -> Unit)? = onLongClick?.let { handler ->
        {
            if (longClickSound != null) {
                performUiAudio(longClickSound)
            }
            handler()
        }
    }
    val wrappedDoubleClick: (() -> Unit)? = onDoubleClick?.let { handler ->
        {
            if (sound != null) {
                performUiAudio(sound)
            }
            if (hapticEffect != null) {
                performHaptic(hapticEffect)
            }
            handler()
        }
    }
    val wrappedOnClick: () -> Unit = {
        if (sound != null) {
            performUiAudio(sound)
        }
        if (hapticEffect != null) {
            performHaptic(hapticEffect)
        }
        onClick()
    }
    val withKeypadShortcut =
        if (enabled && enableLongClickKeypadShortcut && keypadLongClickShortcutEnabled && wrappedLongClick != null) {
            // ui-audio-primitive: Modifier.audioCombinedClickable delegates Key.Menu/Key.SoftLeft to wrappedLongClick with longClickSound
            this.onKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown &&
                    !event.isCtrlPressed &&
                    !event.isAltPressed &&
                    !event.isShiftPressed &&
                    !event.isMetaPressed &&
                    (event.key == Key.Menu || event.key == Key.SoftLeft)
                ) {
                    wrappedLongClick()
                    true
                } else {
                    false
                }
            }
        } else {
            this
        }
    val base = if (interactionSource != null || indication != null) {
        // ui-audio-primitive: Modifier.audioCombinedClickable delegates to Compose combinedClickable with UI audio
        withKeypadShortcut.combinedClickable(
            interactionSource = interactionSource,
            indication = indication,
            enabled = enabled,
            onClickLabel = onClickLabel,
            role = role,
            onLongClickLabel = if (wrappedLongClick != null) onLongClickLabel else null,
            onLongClick = wrappedLongClick,
            onDoubleClick = wrappedDoubleClick,
            hapticFeedbackEnabled = hapticFeedbackEnabled && hapticsEnabled,
            onClick = wrappedOnClick,
        )
    } else {
        // ui-audio-primitive: Modifier.audioCombinedClickable delegates to Compose combinedClickable with UI audio
        withKeypadShortcut.combinedClickable(
            enabled = enabled,
            onClickLabel = onClickLabel,
            role = role,
            onLongClickLabel = if (wrappedLongClick != null) onLongClickLabel else null,
            onLongClick = wrappedLongClick,
            onDoubleClick = wrappedDoubleClick,
            hapticFeedbackEnabled = hapticFeedbackEnabled && hapticsEnabled,
            onClick = wrappedOnClick,
        )
    }
    return if (enabled && wrappedLongClick != null && !onLongClickLabel.isNullOrBlank()) {
        base.semantics {
            customActions = listOf(
                // ui-audio-primitive: Modifier.audioCombinedClickable wraps wrappedLongClick with longClickSound
                CustomAccessibilityAction(label = onLongClickLabel) {
                    wrappedLongClick()
                    true
                },
            )
        }
    } else {
        base
    }
}

/**
 * Creates a [CustomAccessibilityAction] that reads [LocalUiAudioFeedback] and dispatches [sound]
 * (defaulting to [UiInteractionSound.BUTTON_TAP]) and optional [hapticEffect] (via
 * [rememberHapticPerformer]) before invoking [action]. Pass `sound = null` for intentionally quiet
 * actions or callbacks that already emit UI interaction audio.
 */
@Composable
fun audioCustomAccessibilityAction(
    label: String,
    sound: UiInteractionSound? = UiInteractionSound.BUTTON_TAP,
    hapticEffect: HapticEffect? = null,
    action: () -> Boolean,
): CustomAccessibilityAction {
    val performUiAudio = LocalUiAudioFeedback.current
    val performHaptic = rememberHapticPerformer()
    return audioCustomAccessibilityAction(
        label = label,
        performUiAudio = performUiAudio,
        sound = sound,
        performHaptic = performHaptic,
        hapticEffect = hapticEffect,
        action = action,
    )
}

/**
 * Non-composable [CustomAccessibilityAction] builder for pure-Kotlin semantics helpers and
 * `Modifier.semantics { ... }` blocks that dispatches [sound] (defaulting to
 * [UiInteractionSound.BUTTON_TAP]) via [performUiAudio] and optional [hapticEffect] via
 * [performHaptic] before invoking [action]. Pass `sound = null` for intentionally quiet actions or
 * callbacks that already emit UI interaction audio.
 */
fun audioCustomAccessibilityAction(
    label: String,
    performUiAudio: (UiInteractionSound) -> Unit,
    sound: UiInteractionSound? = UiInteractionSound.BUTTON_TAP,
    performHaptic: ((HapticEffect) -> Unit)? = null,
    hapticEffect: HapticEffect? = null,
    action: () -> Boolean,
): CustomAccessibilityAction {
    // ui-audio-primitive: audioCustomAccessibilityAction delegates to CustomAccessibilityAction with UI audio
    return CustomAccessibilityAction(label = label) {
        if (sound != null) {
            performUiAudio(sound)
        }
        if (hapticEffect != null) {
            performHaptic?.invoke(hapticEffect)
        }
        action()
    }
}

/**
 * Audio-aware [toggleable] modifier that reads [LocalUiAudioFeedback] and dispatches
 * [LinkpointUiAudio.performToggle] (`TOGGLE_ON` / `TOGGLE_OFF`) by default, or the cue returned
 * by [sound] when overridden, and optional [hapticEffect] (via [rememberHapticPerformer]) before
 * invoking [onValueChange] when [enabled] is `true`.
 */
@Composable
fun Modifier.audioToggleable(
    value: Boolean,
    enabled: Boolean = true,
    role: Role? = null,
    onClickLabel: String? = null,
    sound: ((Boolean) -> UiInteractionSound?)? = null,
    hapticEffect: ((Boolean) -> HapticEffect?)? = null,
    onValueChange: (Boolean) -> Unit,
): Modifier {
    val performUiAudio = LocalUiAudioFeedback.current
    val performHaptic = rememberHapticPerformer()
    val base = if (onClickLabel != null) {
        this.semantics {
            onClick(label = onClickLabel, action = null)
        }
    } else {
        this
    }
    // ui-audio-primitive: Modifier.audioToggleable delegates to Compose toggleable with UI audio
    return base.toggleable(
        value = value,
        enabled = enabled,
        role = role,
        onValueChange = { nextValue ->
            if (sound != null) {
                sound(nextValue)?.let(performUiAudio)
            } else {
                LinkpointUiAudio.performToggle(performUiAudio, nextValue)
            }
            hapticEffect?.invoke(nextValue)?.let(performHaptic)
            onValueChange(nextValue)
        },
    )
}

/**
 * Audio-aware [toggleable] modifier overload accepting explicit [interactionSource] and
 * [indication] (for controls with custom ripples or focus rings such as desktop menu items
 * and taskbar toggles), with optional [hapticEffect] (via [rememberHapticPerformer]).
 */
@Composable
fun Modifier.audioToggleable(
    value: Boolean,
    interactionSource: MutableInteractionSource?,
    indication: Indication?,
    enabled: Boolean = true,
    role: Role? = null,
    onClickLabel: String? = null,
    sound: ((Boolean) -> UiInteractionSound?)? = null,
    hapticEffect: ((Boolean) -> HapticEffect?)? = null,
    onValueChange: (Boolean) -> Unit,
): Modifier {
    val performUiAudio = LocalUiAudioFeedback.current
    val performHaptic = rememberHapticPerformer()
    val base = if (onClickLabel != null) {
        this.semantics {
            onClick(label = onClickLabel, action = null)
        }
    } else {
        this
    }
    // ui-audio-primitive: Modifier.audioToggleable overload delegates to Compose toggleable with UI audio
    return base.toggleable(
        value = value,
        interactionSource = interactionSource,
        indication = indication,
        enabled = enabled,
        role = role,
        onValueChange = { nextValue ->
            if (sound != null) {
                sound(nextValue)?.let(performUiAudio)
            } else {
                LinkpointUiAudio.performToggle(performUiAudio, nextValue)
            }
            hapticEffect?.invoke(nextValue)?.let(performHaptic)
            onValueChange(nextValue)
        },
    )
}

/**
 * Audio-aware [selectable] modifier that reads [LocalUiAudioFeedback] and dispatches [sound]
 * (defaulting to [UiInteractionSound.SELECTION_TICK]) and optional [hapticEffect] (via
 * [rememberHapticPerformer]) before invoking [onClick] when [enabled] is `true`. When
 * [suppressWhenSelected] is `true` (the default), tapping an already selected item suppresses both
 * audio and haptic feedback.
 */
@Composable
fun Modifier.audioSelectable(
    selected: Boolean,
    enabled: Boolean = true,
    role: Role? = null,
    onClickLabel: String? = null,
    sound: UiInteractionSound? = UiInteractionSound.SELECTION_TICK,
    suppressWhenSelected: Boolean = true,
    hapticEffect: HapticEffect? = null,
    onClick: () -> Unit,
): Modifier {
    val performUiAudio = LocalUiAudioFeedback.current
    val performHaptic = rememberHapticPerformer()
    val base = if (onClickLabel != null) {
        this.semantics {
            onClick(label = onClickLabel, action = null)
        }
    } else {
        this
    }
    // ui-audio-primitive: Modifier.audioSelectable delegates to Compose selectable with UI audio
    return base.selectable(
        selected = selected,
        enabled = enabled,
        role = role,
        onClick = {
            val shouldEmitFeedback = !suppressWhenSelected || !selected
            if (sound != null && shouldEmitFeedback) {
                performUiAudio(sound)
            }
            if (hapticEffect != null && shouldEmitFeedback) {
                performHaptic(hapticEffect)
            }
            onClick()
        },
    )
}

/**
 * Audio-aware [selectable] modifier overload accepting explicit [interactionSource] and
 * [indication] (for controls with custom ripples or focus rings such as shell tabs).
 */
@Composable
fun Modifier.audioSelectable(
    selected: Boolean,
    interactionSource: MutableInteractionSource?,
    indication: Indication?,
    enabled: Boolean = true,
    role: Role? = null,
    onClickLabel: String? = null,
    sound: UiInteractionSound? = UiInteractionSound.SELECTION_TICK,
    suppressWhenSelected: Boolean = true,
    hapticEffect: HapticEffect? = null,
    onClick: () -> Unit,
): Modifier {
    val performUiAudio = LocalUiAudioFeedback.current
    val performHaptic = rememberHapticPerformer()
    val base = if (onClickLabel != null) {
        this.semantics {
            onClick(label = onClickLabel, action = null)
        }
    } else {
        this
    }
    // ui-audio-primitive: Modifier.audioSelectable overload delegates to Compose selectable with UI audio
    return base.selectable(
        selected = selected,
        interactionSource = interactionSource,
        indication = indication,
        enabled = enabled,
        role = role,
        onClick = {
            val shouldEmitFeedback = !suppressWhenSelected || !selected
            if (sound != null && shouldEmitFeedback) {
                performUiAudio(sound)
            }
            if (hapticEffect != null && shouldEmitFeedback) {
                performHaptic(hapticEffect)
            }
            onClick()
        },
    )
}

/**
 * Opt-in clickable modifier pairing [Modifier.themedInteractiveState] (hover/press overlay,
 * layout-pack border feedback, and pointer hover icon) with [Modifier.audioClickable] over a
 * single shared [MutableInteractionSource].
 */
@Composable
fun Modifier.themedAudioClickable(
    enabled: Boolean = true,
    onClickLabel: String? = null,
    role: Role? = null,
    shape: Shape = LocalLinkpointLook.current.buttonShape,
    pointerIcon: PointerIcon? = PointerIcon.Hand,
    stateTokens: ThemedControlStateTokens = rememberThemedControlStateTokens(),
    borderWidth: Dp = LocalLinkpointLook.current.controlBorderWidth,
    drawBorder: Boolean = LocalLinkpointLook.current.shouldDrawInteractiveBorder(),
    enableHover: Boolean = true,
    interactionSource: MutableInteractionSource? = null,
    indication: Indication? = LocalIndication.current,
    sound: UiInteractionSound? = UiInteractionSound.BUTTON_TAP,
    hapticEffect: HapticEffect? = null,
    onClick: () -> Unit,
): Modifier {
    val resolvedInteractionSource = interactionSource ?: remember { MutableInteractionSource() }
    return this
        .themedInteractiveState(
            interactionSource = resolvedInteractionSource,
            enabled = enabled,
            shape = shape,
            pointerIcon = pointerIcon,
            stateTokens = stateTokens,
            borderWidth = borderWidth,
            drawBorder = drawBorder,
            enableHover = enableHover,
        )
        .audioClickable(
            interactionSource = resolvedInteractionSource,
            indication = indication,
            enabled = enabled,
            onClickLabel = onClickLabel,
            role = role,
            sound = sound,
            hapticEffect = hapticEffect,
            onClick = onClick,
        )
}

/**
 * Opt-in selectable modifier pairing [Modifier.themedInteractiveState] (hover/press overlay,
 * layout-pack border feedback, and pointer hover icon) with [Modifier.audioSelectable] over a
 * single shared [MutableInteractionSource].
 */
@Composable
fun Modifier.themedAudioSelectable(
    selected: Boolean,
    enabled: Boolean = true,
    role: Role? = null,
    onClickLabel: String? = null,
    shape: Shape = LocalLinkpointLook.current.buttonShape,
    pointerIcon: PointerIcon? = PointerIcon.Hand,
    stateTokens: ThemedControlStateTokens = rememberThemedControlStateTokens(),
    borderWidth: Dp = LocalLinkpointLook.current.controlBorderWidth,
    drawBorder: Boolean = LocalLinkpointLook.current.shouldDrawInteractiveBorder(),
    enableHover: Boolean = true,
    interactionSource: MutableInteractionSource? = null,
    indication: Indication? = LocalIndication.current,
    sound: UiInteractionSound? = UiInteractionSound.SELECTION_TICK,
    suppressWhenSelected: Boolean = true,
    hapticEffect: HapticEffect? = null,
    onClick: () -> Unit,
): Modifier {
    val resolvedInteractionSource = interactionSource ?: remember { MutableInteractionSource() }
    return this
        .themedInteractiveState(
            interactionSource = resolvedInteractionSource,
            enabled = enabled,
            shape = shape,
            pointerIcon = pointerIcon,
            stateTokens = stateTokens,
            borderWidth = borderWidth,
            drawBorder = drawBorder,
            enableHover = enableHover,
        )
        .audioSelectable(
            selected = selected,
            interactionSource = resolvedInteractionSource,
            indication = indication,
            enabled = enabled,
            role = role,
            onClickLabel = onClickLabel,
            sound = sound,
            suppressWhenSelected = suppressWhenSelected,
            hapticEffect = hapticEffect,
            onClick = onClick,
        )
}

/**
 * Opt-in toggleable modifier pairing [Modifier.themedInteractiveState] (hover/press overlay,
 * layout-pack border feedback, and pointer hover icon) with [Modifier.audioToggleable] over a
 * single shared [MutableInteractionSource].
 */
@Composable
fun Modifier.themedAudioToggleable(
    value: Boolean,
    enabled: Boolean = true,
    role: Role? = null,
    onClickLabel: String? = null,
    shape: Shape = LocalLinkpointLook.current.buttonShape,
    pointerIcon: PointerIcon? = PointerIcon.Hand,
    stateTokens: ThemedControlStateTokens = rememberThemedControlStateTokens(),
    borderWidth: Dp = LocalLinkpointLook.current.controlBorderWidth,
    drawBorder: Boolean = LocalLinkpointLook.current.shouldDrawInteractiveBorder(),
    enableHover: Boolean = true,
    interactionSource: MutableInteractionSource? = null,
    indication: Indication? = LocalIndication.current,
    sound: ((Boolean) -> UiInteractionSound?)? = null,
    hapticEffect: ((Boolean) -> HapticEffect?)? = null,
    onValueChange: (Boolean) -> Unit,
): Modifier {
    val resolvedInteractionSource = interactionSource ?: remember { MutableInteractionSource() }
    return this
        .themedInteractiveState(
            interactionSource = resolvedInteractionSource,
            enabled = enabled,
            shape = shape,
            pointerIcon = pointerIcon,
            stateTokens = stateTokens,
            borderWidth = borderWidth,
            drawBorder = drawBorder,
            enableHover = enableHover,
        )
        .audioToggleable(
            value = value,
            interactionSource = resolvedInteractionSource,
            indication = indication,
            enabled = enabled,
            role = role,
            onClickLabel = onClickLabel,
            sound = sound,
            hapticEffect = hapticEffect,
            onValueChange = onValueChange,
        )
}

/**
 * Opt-in combined-clickable modifier pairing [Modifier.themedInteractiveState] (hover/press
 * overlay, layout-pack border feedback, and pointer hover icon) with
 * [Modifier.audioCombinedClickable] over a single shared [MutableInteractionSource], while
 * preserving all WCAG 2.2 accessibility label checks, [CustomAccessibilityAction] registration,
 * and `Key.Menu` / `Key.SoftLeft` keypad long-click shortcuts.
 */
@Composable
fun Modifier.themedAudioCombinedClickable(
    onClickLabel: String,
    enabled: Boolean = true,
    role: Role = Role.Button,
    onLongClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    onDoubleClick: (() -> Unit)? = null,
    hapticFeedbackEnabled: Boolean = true,
    shape: Shape = LocalLinkpointLook.current.buttonShape,
    pointerIcon: PointerIcon? = PointerIcon.Hand,
    stateTokens: ThemedControlStateTokens = rememberThemedControlStateTokens(),
    borderWidth: Dp = LocalLinkpointLook.current.controlBorderWidth,
    drawBorder: Boolean = LocalLinkpointLook.current.shouldDrawInteractiveBorder(),
    enableHover: Boolean = true,
    interactionSource: MutableInteractionSource? = null,
    indication: Indication? = LocalIndication.current,
    sound: UiInteractionSound? = UiInteractionSound.BUTTON_TAP,
    longClickSound: UiInteractionSound? = sound,
    hapticEffect: HapticEffect? = null,
    enableLongClickKeypadShortcut: Boolean = true,
    keypadLongClickShortcutEnabled: Boolean = true,
    onClick: () -> Unit,
): Modifier {
    val resolvedInteractionSource = interactionSource ?: remember { MutableInteractionSource() }
    return this
        .themedInteractiveState(
            interactionSource = resolvedInteractionSource,
            enabled = enabled,
            shape = shape,
            pointerIcon = pointerIcon,
            stateTokens = stateTokens,
            borderWidth = borderWidth,
            drawBorder = drawBorder,
            enableHover = enableHover,
        )
        .audioCombinedClickable(
            onClickLabel = onClickLabel,
            enabled = enabled,
            role = role,
            onLongClickLabel = onLongClickLabel,
            onLongClick = onLongClick,
            onDoubleClick = onDoubleClick,
            hapticFeedbackEnabled = hapticFeedbackEnabled,
            sound = sound,
            longClickSound = longClickSound,
            hapticEffect = hapticEffect,
            interactionSource = resolvedInteractionSource,
            indication = indication,
            enableLongClickKeypadShortcut = enableLongClickKeypadShortcut,
            keypadLongClickShortcutEnabled = keypadLongClickShortcutEnabled,
            onClick = onClick,
        )
}

/**
 * Audio-aware [PredictiveBackHandler] wrapper that collects predictive back progress events via
 * [onProgress], invokes [onCancel] when the gesture is cancelled (emitting zero audio cues and
 * rethrowing [CancellationException]), and dispatches [sound] (defaulting to
 * [UiInteractionSound.DRAWER_CLOSE]) before invoking [onCommit] when the gesture commits. Pass
 * `sound = null` for intentionally quiet back actions or callbacks that manage their own
 * transition audio.
 */
@Composable
fun AudioPredictiveBackHandler(
    enabled: Boolean = true,
    sound: UiInteractionSound? = UiInteractionSound.DRAWER_CLOSE,
    onProgress: suspend (BackEventCompat) -> Unit = {},
    onCancel: () -> Unit = {},
    onCommit: suspend () -> Unit,
) {
    val performUiAudio = LocalUiAudioFeedback.current
    val currentPerformUiAudio by rememberUpdatedState(performUiAudio)
    val currentSound by rememberUpdatedState(sound)
    val currentOnProgress by rememberUpdatedState(onProgress)
    val currentOnCancel by rememberUpdatedState(onCancel)
    val currentOnCommit by rememberUpdatedState(onCommit)
    // ui-audio-primitive: AudioPredictiveBackHandler wraps Compose PredictiveBackHandler with UI audio
    PredictiveBackHandler(enabled = enabled) { progressFlow ->
        var committed = false
        try {
            progressFlow.collect { event ->
                currentOnProgress(event)
            }
            committed = true
            currentSound?.let(currentPerformUiAudio)
            currentOnCommit()
        } catch (e: CancellationException) {
            if (!committed) {
                currentOnCancel()
            }
            throw e
        }
    }
}

/**
 * Indicates that an enclosing modal, sheet, or overlay host is actively emitting
 * [UiInteractionSound.DRAWER_OPEN] / [UiInteractionSound.DRAWER_CLOSE] transition audio, so
 * nested [ThemedToolPanel] close buttons suppress their default [UiInteractionSound.BUTTON_TAP].
 */
val LocalModalTransitionAudioActive = staticCompositionLocalOf { false }

/**
 * Optional one-shot close-cue trigger exposed by an enclosing modal, sheet, or overlay host so
 * nested close buttons (such as [ThemedToolPanel]'s X button inside an untitled
 * [ThemedBottomSheet]) emit [UiInteractionSound.DRAWER_CLOSE] once before invoking their close
 * callback without double-firing if the host's dismiss handler also runs.
 */
val LocalModalTransitionCloseAudio = staticCompositionLocalOf<(() -> Unit)?> { null }

/**
 * Per-overlay-lifecycle coordinator tracking one-shot [UiInteractionSound.DRAWER_OPEN] and
 * [UiInteractionSound.DRAWER_CLOSE] transition cues.
 *
 * - Emits [UiInteractionSound.DRAWER_OPEN] at most once per overlay lifecycle (preserving
 *   [openCueEmitted] across configuration changes when created via
 *   [rememberModalTransitionAudioController]).
 * - Emits [UiInteractionSound.DRAWER_CLOSE] at most once on user-initiated dismissal when
 *   [canDismiss] is `true`. Programmatic removal from composition never emits a close cue.
 */
class ModalTransitionAudioController(
    private val performAudio: (UiInteractionSound) -> Unit,
    initialEnabled: Boolean = true,
    initialCanDismiss: Boolean = true,
    initialOpenEmitted: Boolean = false,
) {
    var enabled: Boolean = initialEnabled
    var canDismiss: Boolean = initialCanDismiss

    var openCueEmitted: Boolean = initialOpenEmitted
        private set

    var closeCueEmitted: Boolean = false
        private set

    fun emitOpenOnce() {
        if (enabled && !openCueEmitted) {
            openCueEmitted = true
            performAudio(UiInteractionSound.DRAWER_OPEN)
        }
    }

    fun emitCloseOnce() {
        if (enabled && canDismiss && !closeCueEmitted) {
            closeCueEmitted = true
            performAudio(UiInteractionSound.DRAWER_CLOSE)
        }
    }

    /**
     * Emits [UiInteractionSound.DRAWER_CLOSE] at most once when [enabled] is `true`, even if
     * backdrop/Back dismissal is guarded by [canDismiss] (used by explicit header close actions).
     */
    fun emitCloseOnceUnconditionally() {
        if (enabled && !closeCueEmitted) {
            closeCueEmitted = true
            performAudio(UiInteractionSound.DRAWER_CLOSE)
        }
    }

    fun reset() {
        openCueEmitted = false
        closeCueEmitted = false
    }
}

/**
 * Remembers a [ModalTransitionAudioController] scoped to [lifecycleKey], preserving
 * [ModalTransitionAudioController.openCueEmitted] across configuration changes via
 * [rememberSaveable] and optionally emitting [UiInteractionSound.DRAWER_OPEN] once on entry.
 */
@Composable
fun rememberModalTransitionAudioController(
    playTransitionSound: Boolean = true,
    canDismiss: Boolean = true,
    lifecycleKey: Any? = Unit,
    autoEmitOpen: Boolean = true,
): ModalTransitionAudioController {
    val performUiAudio = rememberUiAudioPerformer()
    val currentPerformUiAudio by rememberUpdatedState(performUiAudio)
    var savedOpenEmitted by rememberSaveable(lifecycleKey) { mutableStateOf(false) }
    val controller = remember(lifecycleKey) {
        ModalTransitionAudioController(
            performAudio = { cue -> currentPerformUiAudio(cue) },
            initialEnabled = playTransitionSound,
            initialCanDismiss = canDismiss,
            initialOpenEmitted = savedOpenEmitted,
        )
    }
    controller.enabled = playTransitionSound
    controller.canDismiss = canDismiss
    if (autoEmitOpen) {
        LaunchedEffect(lifecycleKey, playTransitionSound) {
            if (playTransitionSound && !controller.openCueEmitted) {
                controller.emitOpenOnce()
                savedOpenEmitted = controller.openCueEmitted
            }
        }
    }
    return controller
}

/**
 * Exposes [LocalModalTransitionAudioActive] and [LocalModalTransitionCloseAudio] from a host's
 * [ModalTransitionAudioController] to all nested overlay content.
 */
@Composable
fun ProvideModalTransitionAudioScope(
    controller: ModalTransitionAudioController,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(
        LocalModalTransitionAudioActive provides controller.enabled,
        LocalModalTransitionCloseAudio provides if (controller.enabled) controller::emitCloseOnce else null,
        content = content,
    )
}

/**
 * Binds [previewController] to the current composition and [LocalLifecycleOwner] so any active
 * local sound preview is stopped (releasing `tonePreviewFocus` in
 * [app.linkpoint.viewer.audio.AppAudioFocusCoordinator]) whenever the host pauses
 * ([Lifecycle.Event.ON_PAUSE]) or the composable leaves composition (`onDispose`).
 *
 * Attach at the screen or sheet root — never inside a `LazyColumn` item — so scrolling does not
 * interrupt playback while navigating away or pausing stops it immediately.
 */
@Composable
fun ScopedSoundPreviewEffect(
    previewController: SoundPreviewController,
    enabled: Boolean = true,
) {
    if (!enabled) return
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(previewController, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                previewController.stop()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            previewController.stop()
        }
    }
}
