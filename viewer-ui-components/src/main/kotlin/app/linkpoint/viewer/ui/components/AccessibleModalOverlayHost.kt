package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.linkpoint.viewer.theme.RegisterBackdropBlurOverlay
import app.linkpoint.viewer.theme.SyncDialogWindowDimBehind
import app.linkpoint.viewer.theme.SyncDialogWindowSystemBars
import app.linkpoint.viewer.ui.LocalHostImeVisible
import app.linkpoint.viewer.ui.LocalKeypadMode
import app.linkpoint.viewer.ui.LocalSoftKeyRegistry
import app.linkpoint.viewer.ui.ModalSoftKeyBar
import app.linkpoint.viewer.ui.RegisterSoftKeys
import app.linkpoint.viewer.ui.SoftKeyAction
import app.linkpoint.viewer.ui.SoftKeyPriority
import app.linkpoint.viewer.ui.rememberEffectiveImeVisible
import app.linkpoint.viewer.ui.safeAreaChromePadding
import app.linkpoint.viewer.ui.safeSnackbarInsets
/**
 * Consumes pointer taps on modal surface containers so tapping empty space inside a popover or
 * dialog card does not fall through to the backdrop dismiss scrim, without creating a focusable
 * D-pad or keyboard stop.
 */
fun Modifier.consumeModalSurfaceTaps(): Modifier = pointerInput(Unit) {
    // ui-audio-quiet: consumes interior modal surface taps without dismissing or triggering action
    detectTapGestures { /* consume taps inside modal surface */ }
}

/**
 * Shared modal overlay host backed by Compose [Dialog] so Android isolates keyboard, D-pad,
 * Switch Access, and TalkBack traversal from obscured background screens and `WorldSurfaceView`
 * (WCAG 2.2 SC 2.4.11, SC 2.4.7, SC 2.4.3, SC 2.1.2; Failures F85 & F78; Techniques G59 & G21).
 *
 * - Renders a touch-only backdrop scrim using [detectTapGestures] instead of a focusable
 *   `Role.Button` with `indication = null`, eliminating invisible keyboard focus stops while
 *   preserving pointer tap-outside dismissal.
 * - Moves initial focus to the panel heading bound via [Modifier.linkpointFocusableHeader] using
 *   [NonModalPanelFocusEffect] and marks the container with [Modifier.accessibleOverlayPane].
 * - Handles hardware `Key.Escape` and Android Back when [canDismiss] is `true`.
 * - Wraps [content] in [HingeSafeModalFrame] with `fillWindowWhenUnconstrained = true` so overlays
 *   stay inside one hinge-safe half-pane on foldables while keeping the scrim full-window.
 */
@Composable
fun AccessibleModalOverlayHost(
    paneTitle: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    canDismiss: Boolean = true,
    scrimColor: Color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.55f),
    contentAlignment: Alignment = Alignment.Center,
    overlayTestTag: String? = null,
    scrimTestTag: String? = null,
    headerFocusRequester: FocusRequester = remember { FocusRequester() },
    restoreFocusRequester: FocusRequester? = null,
    focusKey: Any? = Unit,
    playTransitionSound: Boolean = true,
    softKeyLeft: SoftKeyAction? = null,
    softKeyCenter: SoftKeyAction? = null,
    softKeyRight: SoftKeyAction? = null,
    onBackOverride: (() -> Boolean)? = null,
    applySafeAreaPadding: Boolean = false,
    blurBackdrop: Boolean = scrimColor.alpha > 0f,
    content: @Composable BoxScope.(headerFocusRequester: FocusRequester, dismissOverlay: () -> Unit) -> Unit,
) {
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val currentCanDismiss by rememberUpdatedState(canDismiss)
    val currentOnBackOverride by rememberUpdatedState(onBackOverride)
    val transitionAudio = rememberModalTransitionAudioController(
        playTransitionSound = playTransitionSound,
        canDismiss = canDismiss,
    )
    val handleDismiss: () -> Unit = {
        if (currentCanDismiss) {
            transitionAudio.emitCloseOnce()
            currentOnDismiss()
        }
    }
    val softKeyRegistry = LocalSoftKeyRegistry.current
    val defaultOverlayCloseLabel = viewerStringResource("shell_soft_key_close", "Close")

    val dpadCaptureCoordinator = remember { DpadCaptureCoordinator() }
    val hostDensity = LocalDensity.current
    val hostInputModeManager = LocalInputModeManager.current
    val hostImeVisible = rememberEffectiveImeVisible()

    RegisterBackdropBlurOverlay(enabled = blurBackdrop)
    // ui-audio-primitive: AccessibleModalOverlayHost hosts themed modal Dialog with overlay audio
    Dialog(
        onDismissRequest = {
            if (currentOnBackOverride?.invoke() == true) {
                // Consumed by caller back override before fallback dismissal.
            } else if (currentCanDismiss) {
                handleDismiss()
            }
        },
        properties = DialogProperties(
            dismissOnBackPress = canDismiss,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        SyncDialogWindowSystemBars()
        SyncDialogWindowDimBehind(dimBehind = false)
        val modalSnackbarHostState = rememberModalSnackbarHostState()
        ProvideModalBackPressedDispatcherOwner { dialogBackDispatcher ->
            val handleBackOrDismiss: () -> Unit = {
                val _ = dispatchModalBackOrDismiss(
                    backDispatcher = dialogBackDispatcher,
                    canDismissOnBack = currentCanDismiss,
                    onDismiss = handleDismiss,
                    onBackOverride = currentOnBackOverride,
                )
            }
            val resolvedSoftKeyRight = softKeyRight ?: if (canDismiss) {
                SoftKeyAction(
                    label = defaultOverlayCloseLabel,
                    // ui-audio-primitive: handleDismiss emits modal close transition audio
                    sound = null,
                    allowDuringTextInput = true,
                    onInvoke = handleBackOrDismiss,
                )
            } else {
                null
            }
            RegisterSoftKeys(
                left = softKeyLeft,
                center = softKeyCenter,
                right = resolvedSoftKeyRight,
                priority = SoftKeyPriority.MODAL,
            )
            CompositionLocalProvider(
                LocalDensity provides hostDensity,
                LocalDpadCaptureCoordinator provides dpadCaptureCoordinator,
                LocalHostImeVisible provides hostImeVisible,
                LocalInsideModalWindow provides true,
                LocalSnackbarHostState provides modalSnackbarHostState,
                LocalEmbeddedInPanelSpine provides false,
                LocalPanelSpineHeaderHeightReporter provides null,
            ) {
                ProvideStandaloneModalSurfaceScope {
                    ProvideModalTransitionAudioScope(transitionAudio) {
                        var panelHasFocus by remember { mutableStateOf(false) }
                        NonModalPanelFocusEffect(
                            panelFocusRequester = headerFocusRequester,
                            restoreFocusRequester = restoreFocusRequester,
                            focusKey = focusKey,
                            panelHasFocus = { panelHasFocus },
                            restoreInputModeManager = hostInputModeManager,
                        )

                        val imeVisible = rememberEffectiveImeVisible()
                        val showModalSoftKeyBar = LocalKeypadMode.current.isKeypadActive && !imeVisible
                        val overlayView = LocalView.current
                        Box(
                            modifier = modifier
                                .fillMaxSize()
                                .onFocusChanged { panelHasFocus = it.hasFocus }
                                .then(if (overlayTestTag != null) Modifier.testTag(overlayTestTag) else Modifier)
                                .accessibleOverlayPane(paneTitle)
                                // ui-audio-primitive: modal overlay host primitive dispatches transition close audio via handleDismiss
                                .onPreviewKeyEvent { keyEvent ->
                                    dispatchModalPreviewKeyEvent(
                                        keyEvent = keyEvent,
                                        softKeyRegistry = softKeyRegistry,
                                        focusedView = overlayView,
                                        isImeVisible = imeVisible,
                                        dpadCaptureCoordinator = dpadCaptureCoordinator,
                                        backDispatcher = dialogBackDispatcher,
                                        canDismissOnBack = currentCanDismiss,
                                        shouldDismissOnEscape = { key, type ->
                                            shouldDismissOverlayOnKeyEvent(key, type, currentCanDismiss)
                                        },
                                        onDismiss = handleDismiss,
                                        onBackOverride = currentOnBackOverride,
                                    )
                                },
                            contentAlignment = contentAlignment,
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(scrimColor)
                                    .pointerInput(Unit) {
                                        // ui-audio-quiet: modal backdrop scrim dismisses via host onDismissRequest audio path
                                        detectTapGestures {
                                            if (currentCanDismiss) {
                                                handleDismiss()
                                            }
                                        }
                                    }
                                    .then(if (scrimTestTag != null) Modifier.testTag(scrimTestTag) else Modifier),
                            )

                            val safeAreaModifier = when {
                                !applySafeAreaPadding -> Modifier

                                showModalSoftKeyBar -> Modifier.safeAreaChromePadding(
                                    WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
                                )

                                else -> Modifier.safeAreaChromePadding()
                            }
                            // Keep a single stable Column -> Box tree inside HingeSafeModalFrame so toggling
                            // ModalSoftKeyBar visibility on IME open/close never detaches FocusTargetNode
                            // or TextInputSession for modal text fields while keeping ModalSoftKeyBar inside
                            // the hinge-safe modal pane.
                            HingeSafeModalFrame(
                                paneContentAlignment = contentAlignment,
                                fillWindowWhenUnconstrained = true,
                            ) { _ ->
                                Column(modifier = Modifier.fillMaxSize()) {
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxWidth()
                                            .then(safeAreaModifier)
                                            .imePadding(),
                                        contentAlignment = contentAlignment,
                                    ) {
                                        content(headerFocusRequester, handleDismiss)
                                        ModalSnackbarOverlay(
                                            hostState = modalSnackbarHostState,
                                            windowInsets = if (applySafeAreaPadding || showModalSoftKeyBar) {
                                                WindowInsets(0, 0, 0, 0)
                                            } else {
                                                safeSnackbarInsets()
                                            },
                                        )
                                    }
                                    if (showModalSoftKeyBar) {
                                        ModalSoftKeyBar(
                                            applySystemBarPadding = true,
                                            clampToBookLeadingPane = false,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
