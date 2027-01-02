package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LocalFocusRingShape
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator
import app.linkpoint.viewer.ui.BackHandlerWithSoftKey
import app.linkpoint.viewer.ui.SoftKeyAction
import app.linkpoint.viewer.ui.SoftKeyPriority
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

private const val NON_MODAL_PANEL_FOCUS_MAX_ATTEMPTS = 10

/**
 * Requests focus on this [FocusRequester] without throwing if the target modifier node is not
 * initialized, detached, disabled, or conditionally omitted from composition. Rethrows
 * [CancellationException] so structured coroutine cancellation is preserved.
 */
fun FocusRequester.requestFocusSafely(
    focusDirection: FocusDirection = FocusDirection.Enter,
): Boolean = runCatching {
    requestFocus(focusDirection)
}.onFailure { error ->
    if (error is CancellationException) throw error
}.getOrDefault(false)

/**
 * Restores focus to a previously saved child of this [FocusRequester] without throwing if the
 * focus group is uninitialized or detached. Rethrows [CancellationException].
 */
@OptIn(ExperimentalComposeUiApi::class)
fun FocusRequester.restoreFocusedChildSafely(): Boolean = runCatching {
    restoreFocusedChild()
}.onFailure { error ->
    if (error is CancellationException) throw error
}.getOrDefault(false)

/**
 * Saves the currently focused child of this [FocusRequester] without throwing if the focus group
 * is uninitialized or detached. Rethrows [CancellationException].
 */
@OptIn(ExperimentalComposeUiApi::class)
fun FocusRequester.saveFocusedChildSafely(): Boolean = runCatching {
    saveFocusedChild()
}.onFailure { error ->
    if (error is CancellationException) throw error
}.getOrDefault(false)

/**
 * Transfers keyboard/TalkBack focus into a non-modal panel header when mounted or when [focusKey]
 * changes, and restores focus to [restoreFocusRequester] when disposed (WCAG 2.2 SC 2.4.3, G59).
 *
 * Retries are bounded to [NON_MODAL_PANEL_FOCUS_MAX_ATTEMPTS] frames and stop immediately as soon
 * as [panelHasFocus] reports that the panel or any descendant holds focus or `requestFocus`
 * succeeds, preventing the header from stealing focus from user-tapped inputs or auto-focused
 * child controls.
 */
@Composable
fun NonModalPanelFocusEffect(
    panelFocusRequester: FocusRequester,
    restoreFocusRequester: FocusRequester? = null,
    focusKey: Any? = Unit,
    panelHasFocus: () -> Boolean = { false },
    restoreInputModeManager: InputModeManager? = null,
) {
    val currentPanelHasFocus by rememberUpdatedState(panelHasFocus)
    val inputModeManager = LocalInputModeManager.current
    val effectiveRestoreInputModeManager = restoreInputModeManager ?: inputModeManager
    LaunchedEffect(focusKey) {
        // Sheet/modal containers can attach a few frames after this effect first runs; a single
        // request can be silently lost in that window. Retry across a short bounded window only
        // while nothing inside the panel holds focus, and stop immediately once the panel or any
        // descendant receives focus.
        repeat(NON_MODAL_PANEL_FOCUS_MAX_ATTEMPTS) {
            if (currentPanelHasFocus()) return@LaunchedEffect
            val _ = inputModeManager.requestInputMode(InputMode.Keyboard)
            val focusGranted = panelFocusRequester.requestFocusSafely(FocusDirection.Enter)
            if (focusGranted || currentPanelHasFocus()) return@LaunchedEffect
            withFrameNanos { }
        }
    }
    DisposableEffect(restoreFocusRequester) {
        onDispose {
            restoreFocusRequester?.let { requester ->
                val _ = effectiveRestoreInputModeManager.requestInputMode(InputMode.Keyboard)
                val _ = requester.requestFocusSafely()
            }
        }
    }
}

/**
 * Draws a WCAG 2.2 SC 2.4.7 / SC 1.4.11 / SC 2.4.13 two-color focus indicator (2 dp primary ring
 * backed by a 1 dp contrasting halo per Techniques G195 & C40) in the content draw phase when
 * [interactionSource] reports focus. Drawing via [drawWithContent] avoids layout shifts and
 * prevents clipping inside fixed-height rows.
 */
fun Modifier.linkpointFocusRing(
    interactionSource: InteractionSource,
    shape: Shape? = null,
    ringWidth: Dp = 2.dp,
    haloWidth: Dp = 1.dp,
): Modifier = linkpointFocusRingIndicator(
    interactionSource = interactionSource,
    shape = shape,
    ringWidth = ringWidth,
    haloWidth = haloWidth,
)

/**
 * Makes a non-clickable interactive surface or custom control keyboard/D-pad/Switch-Access
 * focusable with a contrast-verified two-color focus ring (WCAG 2.2 SC 2.4.7, SC 1.4.11, F78).
 */
@Composable
fun Modifier.linkpointFocusable(
    shape: Shape? = null,
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource? = null,
    ringWidth: Dp = 2.dp,
    haloWidth: Dp = 1.dp,
): Modifier {
    val resolvedInteractionSource = interactionSource ?: remember { MutableInteractionSource() }
    return this
        .linkpointFocusRing(
            interactionSource = resolvedInteractionSource,
            shape = shape,
            ringWidth = ringWidth,
            haloWidth = haloWidth,
        )
        .focusable(
            enabled = enabled,
            interactionSource = resolvedInteractionSource,
        )
}

/**
 * Automatically scrolls this control into view within any enclosing scroll container (such as a
 * `horizontalScroll` strip) whenever keyboard or D-pad focus enters it. Guards `bringIntoView()`
 * on placement and catches [IllegalStateException] if the outer scroll parent is not yet placed.
 */
@Composable
fun Modifier.linkpointBringIntoViewOnFocus(
    enabled: Boolean = true,
): Modifier {
    if (!enabled) return this
    val bringIntoViewRequester = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    var isPlaced by remember { mutableStateOf(false) }
    return this
        .onGloballyPositioned { coords ->
            isPlaced = coords.isAttached && coords.size.width > 0 && coords.size.height > 0
        }
        .bringIntoViewRequester(bringIntoViewRequester)
        .onFocusChanged { focusState ->
            if (focusState.hasFocus && isPlaced) {
                val _ = scope.launch {
                    try {
                        bringIntoViewRequester.bringIntoView()
                    } catch (_: IllegalStateException) {
                        // Outer scroll parent not yet placed in compact viewports.
                    }
                }
            }
        }
}

/**
 * CompositionLocal set to `true` inside [LinkpointHorizontalScrollStrip] so shared interactive
 * controls (`ThemedHudChip`, `ThemedChip`, `ThemedIconButton`) automatically attach
 * [Modifier.linkpointBringIntoViewOnFocus] when rendered inside a horizontal strip.
 */
val LocalInsideHorizontalScrollStrip = compositionLocalOf { false }

/**
 * Focus-safe horizontal scrolling strip for compact viewports. Provides
 * [LocalInsideHorizontalScrollStrip] = `true` so shared controls automatically scroll into view
 * when receiving keyboard or D-pad focus. Custom focusable children inside [content] should also
 * attach [Modifier.linkpointBringIntoViewOnFocus].
 */
@Composable
fun LinkpointHorizontalScrollStrip(
    modifier: Modifier = Modifier,
    scrollState: ScrollState = rememberScrollState(),
    horizontalArrangement: Arrangement.Horizontal = Arrangement.Start,
    verticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
    content: @Composable RowScope.() -> Unit,
) {
    CompositionLocalProvider(LocalInsideHorizontalScrollStrip provides true) {
        Row(
            modifier = modifier.horizontalScroll(scrollState),
            horizontalArrangement = horizontalArrangement,
            verticalAlignment = verticalAlignment,
            content = content,
        )
    }
}

/**
 * Focus-safe inline single-line text field wrapper modeled on the desktop taskbar chat input.
 * Binds a shared [MutableInteractionSource] to [Modifier.linkpointFocusRing] on the outer
 * [ThemedSurface] and [BasicTextField], preserves a 48 dp minimum touch target and accessible
 * field label, and dispatches [onSubmit] on hardware `Key.Enter` / `Key.NumPadEnter` as well as
 * IME action triggers.
 */
@Composable
fun LinkpointInlineTextField(
    value: String,
    onValueChange: (String) -> Unit,
    fieldLabel: String,
    modifier: Modifier = Modifier,
    inputModifier: Modifier = Modifier,
    placeholder: String? = null,
    textStyle: TextStyle = MaterialTheme.typography.bodyMedium,
    placeholderStyle: TextStyle = textStyle,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    singleLine: Boolean = true,
    imeAction: ImeAction = ImeAction.Done,
    keyboardOptions: KeyboardOptions = KeyboardOptions(imeAction = imeAction),
    onSubmit: (() -> Unit)? = null,
    shape: Shape? = null,
    containerColor: Color? = null,
    border: BorderStroke? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
    fieldVerticalPadding: Dp = 12.dp,
    minHeight: Dp = 48.dp,
    interactionSource: MutableInteractionSource? = null,
    leadingContent: (@Composable RowScope.() -> Unit)? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val resolvedShape = resolveLinkpointInlineTextFieldShape(
        look = look,
        explicitShape = shape,
        singleLine = singleLine,
    )
    val resolvedContainerColor = resolveLinkpointInlineTextFieldContainerColor(
        look = look,
        colorScheme = cs,
        explicitContainerColor = containerColor,
    )
    val resolvedBorder = resolveLinkpointInlineTextFieldBorder(
        look = look,
        outlineColor = cs.outlineVariant,
        explicitBorder = border,
    )
    val resolvedInteractionSource = interactionSource ?: remember { MutableInteractionSource() }
    val resolvedKeyboardActions = if (onSubmit != null) {
        KeyboardActions(
            onDone = { onSubmit() },
            onGo = { onSubmit() },
            onSearch = { onSubmit() },
            onSend = { onSubmit() },
        )
    } else {
        KeyboardActions.Default
    }

    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        shape = resolvedShape,
        containerColor = resolvedContainerColor,
        border = resolvedBorder,
        allowRuleBorderRouting = false,
        allowNeutralCardFillNormalization = false,
        enabled = enabled,
        modifier = modifier
            .defaultMinSize(minHeight = minHeight)
            .linkpointFocusRing(interactionSource = resolvedInteractionSource, shape = resolvedShape),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(contentPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            if (leadingContent != null) {
                leadingContent()
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                readOnly = readOnly,
                singleLine = singleLine,
                interactionSource = resolvedInteractionSource,
                textStyle = textStyle.copy(color = contentCs.onSurface),
                cursorBrush = SolidColor(contentCs.primary),
                keyboardOptions = keyboardOptions,
                keyboardActions = resolvedKeyboardActions,
                decorationBox = { innerTextField ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .padding(vertical = fieldVerticalPadding),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (value.isEmpty() && !placeholder.isNullOrBlank()) {
                            Text(
                                text = placeholder,
                                style = placeholderStyle,
                                color = contentCs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        innerTextField()
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .then(if (!readOnly) Modifier.autoWorldTextInputFocus() else Modifier)
                    .defaultMinSize(minHeight = 48.dp)
                    .linkpointFieldLabel(fieldLabel)
                    .then(
                        if (onSubmit != null) {
                            // ui-audio-primitive: inline text field delegates Enter submission to caller onSubmit callback
                            Modifier.onPreviewKeyEvent { keyEvent ->
                                handleInlineTextFieldEnterKeyEvent(
                                    keyEvent = keyEvent,
                                    singleLine = singleLine,
                                    onSubmit = onSubmit,
                                )
                            }
                        } else {
                            Modifier
                        },
                    )
                    .then(inputModifier),
            )
            if (trailingContent != null) {
                trailingContent()
            }
        }
    }
}

/**
 * Disposition for hardware Enter / NumPadEnter preview key events in inline text fields.
 */
internal enum class InlineTextFieldEnterAction {
    IGNORE,
    CONSUME,
    SUBMIT,
}

/**
 * Pure key-event predicate for single-line unmodified hardware `Key.Enter` and `Key.NumPadEnter`
 * handling in inline text fields:
 * - Multiline fields (`singleLine = false`) and modified combinations (`Shift`, `Ctrl`, `Alt`)
 *   return [InlineTextFieldEnterAction.IGNORE] so default editing or global shortcuts run.
 * - Initial `KeyEventType.KeyDown` (`repeatCount == 0`) returns [InlineTextFieldEnterAction.SUBMIT].
 * - Held repeats (`repeatCount > 0`) and matching `KeyEventType.KeyUp` events return
 *   [InlineTextFieldEnterAction.CONSUME] so they neither re-submit nor leak to parent containers.
 */
internal fun resolveInlineTextFieldEnterAction(
    singleLine: Boolean,
    key: Key,
    type: KeyEventType,
    repeatCount: Int,
    isShiftPressed: Boolean,
    isCtrlPressed: Boolean,
    isAltPressed: Boolean,
): InlineTextFieldEnterAction {
    if (!singleLine) return InlineTextFieldEnterAction.IGNORE
    if (key != Key.Enter && key != Key.NumPadEnter) return InlineTextFieldEnterAction.IGNORE
    if (isShiftPressed || isCtrlPressed || isAltPressed) return InlineTextFieldEnterAction.IGNORE
    return when (type) {
        KeyEventType.KeyDown -> {
            if (repeatCount == 0) {
                InlineTextFieldEnterAction.SUBMIT
            } else {
                InlineTextFieldEnterAction.CONSUME
            }
        }

        KeyEventType.KeyUp -> InlineTextFieldEnterAction.CONSUME

        else -> InlineTextFieldEnterAction.IGNORE
    }
}

/**
 * Applies [resolveInlineTextFieldEnterAction] to a Compose [KeyEvent], invoking [onSubmit] only
 * on the initial unmodified single-line `KeyDown` and returning whether the event was consumed.
 */
internal fun handleInlineTextFieldEnterKeyEvent(
    keyEvent: KeyEvent,
    singleLine: Boolean,
    onSubmit: () -> Unit,
): Boolean = when (
    resolveInlineTextFieldEnterAction(
        singleLine = singleLine,
        key = keyEvent.key,
        type = keyEvent.type,
        repeatCount = keyEvent.nativeKeyEvent.repeatCount,
        isShiftPressed = keyEvent.isShiftPressed,
        isCtrlPressed = keyEvent.isCtrlPressed,
        isAltPressed = keyEvent.isAltPressed,
    )
) {
    InlineTextFieldEnterAction.SUBMIT -> {
        onSubmit()
        true
    }

    InlineTextFieldEnterAction.CONSUME -> true

    InlineTextFieldEnterAction.IGNORE -> false
}

/**
 * Semantics property exposing whether a 2D interactive control is currently in D-pad capture mode
 * (arrows manipulate the control) versus navigation mode (arrows move focus past the control).
 */
val DpadCaptureActiveKey: SemanticsPropertyKey<Boolean> = SemanticsPropertyKey("DpadCaptureActive")

var SemanticsPropertyReceiver.dpadCaptureActive: Boolean by DpadCaptureActiveKey

/**
 * Pure key-event predicate for entering D-pad capture mode on an unmodified center/activate key
 * (`Key.DirectionCenter`, `Key.Enter`, `Key.NumPadEnter`, `Key.Spacebar`, or `Key.ButtonA`).
 */
fun isDpadCaptureEnterKey(
    key: Key,
    type: KeyEventType,
    isShiftPressed: Boolean = false,
): Boolean = !isShiftPressed &&
    type == KeyEventType.KeyDown &&
    (key == Key.DirectionCenter || key == Key.Enter || key == Key.NumPadEnter || key == Key.Spacebar || key == Key.ButtonA)

/**
 * Pure key-event predicate for exiting D-pad capture mode (`Key.Back`, `Key.Escape`, or `Key.ButtonB`).
 */
fun isDpadCaptureExitKey(
    key: Key,
    type: KeyEventType,
): Boolean = type == KeyEventType.KeyDown && (key == Key.Back || key == Key.Escape || key == Key.ButtonB)

/**
 * Coordinator provided by modal overlay hosts so a captured 2D child control exits capture mode
 * on `Key.Back` or `Key.Escape` before the enclosing overlay dismisses.
 */
class DpadCaptureCoordinator {
    private var activeExitHandler: (() -> Unit)? = null

    fun register(exitHandler: () -> Unit) {
        activeExitHandler = exitHandler
    }

    fun unregister(exitHandler: () -> Unit) {
        if (activeExitHandler === exitHandler) {
            activeExitHandler = null
        }
    }

    fun tryExitActiveCapture(): Boolean {
        val handler = activeExitHandler ?: return false
        activeExitHandler = null
        handler()
        return true
    }
}

val LocalDpadCaptureCoordinator = staticCompositionLocalOf<DpadCaptureCoordinator?> { null }

/**
 * Controller allowing a host composable to exit an active [linkpointDpadCapture] session
 * programmatically (for example when a captured key opens a detail sheet or callout).
 */
class DpadCaptureController {
    internal var onExitCapture: ((Boolean) -> Unit)? = null

    fun exitCapture(emitAudio: Boolean = false) {
        onExitCapture?.invoke(emitAudio)
    }
}

@Composable
fun rememberDpadCaptureController(): DpadCaptureController = remember { DpadCaptureController() }

/**
 * Shared D-pad focus and capture-mode modifier for 2D interactive controls (joysticks, viewports,
 * minimaps, parcel grids, HUD drag handles, and crop overlays) preventing 4-way D-pad focus traps
 * (WCAG 2.2 SC 2.1.2, SC 2.4.7, SC 1.4.11).
 *
 * - Defaults focused controls to pass-through navigation mode so D-pad arrows move focus past them.
 * - Enters capture mode on unmodified `Key.DirectionCenter`, `Key.Enter`, `Key.NumPadEnter`, or
 *   `Key.Spacebar`.
 * - Exits capture mode on `Key.Back`, `Key.Escape`, or focus loss, invoking [onExitCapture] and
 *   intercepting `Key.Back` before Android system back or modal overlay dismissal.
 * - Forwards non-exit keys (including `Key.Menu` and `Key.SoftLeft`) to [onCapturedKeyEvent] while
 *   captured and registers optional [softKeyLeft], [softKeyCenter], and [softKeyRightLabel] hints
 *   at [SoftKeyPriority.MODAL] via [BackHandlerWithSoftKey].
 * - Draws a contrasting capture-mode outline in `drawWithContent` (zero layout shift on 320x533dp
 *   viewports) and exposes capture state through TalkBack semantics.
 */
@Composable
fun Modifier.linkpointDpadCapture(
    shape: Shape? = null,
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource? = null,
    baseStateDescription: String? = null,
    captureEnabled: Boolean = true,
    controller: DpadCaptureController? = null,
    softKeyLeft: SoftKeyAction? = null,
    softKeyCenter: SoftKeyAction? = null,
    softKeyRightLabel: String? = null,
    onCaptureChanged: ((Boolean) -> Unit)? = null,
    onExitCapture: (() -> Unit)? = null,
    onNavigationKeyEvent: ((KeyEvent) -> Boolean)? = null,
    onCapturedKeyEvent: (KeyEvent) -> Boolean,
): Modifier {
    val currentEnabled by rememberUpdatedState(enabled)
    val currentCaptureEnabled by rememberUpdatedState(captureEnabled)
    val currentOnCaptureChanged by rememberUpdatedState(onCaptureChanged)
    val currentOnExitCapture by rememberUpdatedState(onExitCapture)
    val currentOnNavigationKeyEvent by rememberUpdatedState(onNavigationKeyEvent)
    val currentOnCapturedKeyEvent by rememberUpdatedState(onCapturedKeyEvent)
    val currentPerformUiAudio by rememberUpdatedState(rememberUiAudioPerformer())

    var captured by remember { mutableStateOf(false) }
    var swallowNextExitKeyUp by remember { mutableStateOf<Key?>(null) }
    val coordinator = LocalDpadCaptureCoordinator.current
    val cs = MaterialTheme.colorScheme
    val fallbackShape = shape ?: LocalFocusRingShape.current ?: LocalLinkpointLook.current.cardShape
    val capturedStateLabel = stringResource(UiComponentsR.string.a11y_dpad_capture_active)

    val exitCapture: (Boolean) -> Unit = remember {
        { emitAudio ->
            if (captured) {
                captured = false
                if (emitAudio) {
                    currentPerformUiAudio(UiInteractionSound.TOGGLE_OFF)
                }
                currentOnCaptureChanged?.invoke(false)
                currentOnExitCapture?.invoke()
            }
        }
    }
    val exitCaptureWithAudio: () -> Unit = remember {
        { exitCapture(true) }
    }

    LaunchedEffect(enabled, captureEnabled) {
        if ((!enabled || !captureEnabled) && captured) {
            exitCapture(false)
        }
    }

    DisposableEffect(controller, exitCapture) {
        if (controller != null) {
            controller.onExitCapture = exitCapture
            onDispose {
                if (controller.onExitCapture === exitCapture) {
                    controller.onExitCapture = null
                }
            }
        } else {
            onDispose {}
        }
    }

    DisposableEffect(coordinator, captured) {
        if (coordinator != null && captured) {
            coordinator.register(exitCaptureWithAudio)
            onDispose { coordinator.unregister(exitCaptureWithAudio) }
        } else {
            onDispose {}
        }
    }

    BackHandlerWithSoftKey(
        enabled = captured,
        softKeyLeft = softKeyLeft,
        softKeyCenter = softKeyCenter,
        softKeyRightLabel = softKeyRightLabel,
        softKeyRightSound = null,
        priority = SoftKeyPriority.MODAL,
        onBack = exitCaptureWithAudio,
    )

    return this
        .drawWithContent {
            drawContent()
            if (captured) {
                val outline = fallbackShape.createOutline(size, layoutDirection, this)
                val haloWidthPx = 4.5.dp.toPx()
                val ringWidthPx = 2.5.dp.toPx()
                drawOutline(
                    outline = outline,
                    color = cs.surface,
                    style = Stroke(width = haloWidthPx),
                )
                drawOutline(
                    outline = outline,
                    color = cs.tertiary,
                    style = Stroke(width = ringWidthPx),
                )
            }
        }
        .semantics {
            dpadCaptureActive = captured
            if (captured) {
                liveRegion = LiveRegionMode.Polite
                stateDescription = if (baseStateDescription.isNullOrBlank()) {
                    capturedStateLabel
                } else {
                    "$baseStateDescription. $capturedStateLabel"
                }
            }
        }
        .onFocusChanged { focusState ->
            if (!focusState.hasFocus) {
                swallowNextExitKeyUp = null
                if (captured) {
                    exitCapture(false)
                }
            }
        }
        // ui-audio-primitive: exits D-pad capture via exitCapture(true) which dispatches TOGGLE_OFF audio
        .onPreviewKeyEvent { event ->
            val pendingUp = swallowNextExitKeyUp
            if (pendingUp != null && event.type == KeyEventType.KeyUp && event.key == pendingUp) {
                swallowNextExitKeyUp = null
                return@onPreviewKeyEvent true
            }
            if (captured && isDpadCaptureExitKey(event.key, event.type)) {
                swallowNextExitKeyUp = event.key
                exitCapture(true)
                return@onPreviewKeyEvent true
            }
            false
        }
        .onKeyEvent { event ->
            if (!currentEnabled) return@onKeyEvent false
            if (captured) {
                if (isDpadCaptureExitKey(event.key, event.type)) {
                    swallowNextExitKeyUp = event.key
                    exitCapture(true)
                    return@onKeyEvent true
                }
                currentOnCapturedKeyEvent(event)
            } else if (currentCaptureEnabled && isDpadCaptureEnterKey(event.key, event.type, event.isShiftPressed)) {
                captured = true
                currentPerformUiAudio(UiInteractionSound.TOGGLE_ON)
                currentOnCaptureChanged?.invoke(true)
                true
            } else {
                currentOnNavigationKeyEvent?.invoke(event) ?: false
            }
        }
        .linkpointFocusable(
            shape = shape,
            enabled = enabled,
            interactionSource = interactionSource,
        )
}

fun resolveLinkpointInlineTextFieldShape(
    look: ResolvedLook,
    explicitShape: Shape? = null,
    singleLine: Boolean = true,
): Shape = explicitShape ?: if (!singleLine) look.multilineInputShape else look.inputShape

fun resolveLinkpointInlineTextFieldContainerColor(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    explicitContainerColor: Color? = null,
): Color = explicitContainerColor ?: if (look.look.card == CardStyle.TONAL) {
    look.inputContainer
} else {
    colorScheme.surfaceContainerLow
}

fun resolveLinkpointInlineTextFieldBorder(
    look: ResolvedLook,
    outlineColor: Color,
    explicitBorder: BorderStroke? = null,
): BorderStroke? = explicitBorder ?: if (look.look.card == CardStyle.TONAL && !look.highContrast) {
    null
} else {
    look.borderStroke(outlineColor)
}
