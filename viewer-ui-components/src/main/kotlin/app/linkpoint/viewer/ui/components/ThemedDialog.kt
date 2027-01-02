package app.linkpoint.viewer.ui.components

import android.webkit.WebSettings
import android.webkit.WebView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import app.linkpoint.viewer.theme.DialogFooterDividerKind
import app.linkpoint.viewer.theme.HeadStyle
import app.linkpoint.viewer.theme.LocalAeroGlossHost
import app.linkpoint.viewer.theme.LocalCrtEffectsEnabled
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLargeTypeEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalTonalContainerTier
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.RegisterBackdropBlurOverlay
import app.linkpoint.viewer.theme.SyncDialogWindowDimBehind
import app.linkpoint.viewer.theme.SyncDialogWindowSystemBars
import app.linkpoint.viewer.theme.TonalSurfaceTier
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.resolveTonalSurfaceTier
import app.linkpoint.viewer.ui.CrtScanlineOverlay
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
import kotlinx.coroutines.CancellationException

/**
 * Lightweight audio-aware modal wrapper around [Dialog] for custom modal surfaces and
 * [ThemedToolPanel]-backed dialogs that preserve their own layout geometry, insets, and
 * [DialogProperties].
 *
 * Emits [UiInteractionSound.DRAWER_OPEN] once on initial entry (surviving configuration changes
 * via `rememberSaveable`) and [UiInteractionSound.DRAWER_CLOSE] once on user-initiated dismissal
 * (scrim tap, Back press, or invoking the `dismiss` lambda passed to [content]). Programmatic
 * removal from composition does not emit a close cue.
 *
 * By default ([hingeSafe] = `true`), wraps [content] in [HingeSafeModalFrame] so direct callers
 * avoid foldable hinges in `BOOK` and `TABLETOP` postures while preserving `FLAT` layout geometry.
 * Callers that manage their own [HingeSafeModalFrame] (such as [ThemedBottomSheet]) should pass
 * `hingeSafe = false` to avoid nested frames.
 */
@Composable
fun ThemedModalDialog(
    onDismissRequest: () -> Unit,
    paneTitle: String,
    properties: DialogProperties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    playTransitionSound: Boolean = true,
    canDismiss: Boolean = true,
    onDismissBlocked: (() -> Unit)? = null,
    hingeSafe: Boolean = true,
    paneContentAlignment: Alignment = Alignment.Center,
    paneTestTag: String? = null,
    dimBehind: Boolean = true,
    blurBackdrop: Boolean = dimBehind,
    softKeyLeft: SoftKeyAction? = null,
    softKeyCenter: SoftKeyAction? = null,
    softKeyRight: SoftKeyAction? = null,
    registerSoftKeys: Boolean = true,
    showSoftKeyBar: Boolean = true,
    applySafeAreaInsets: Boolean = false,
    applyImePadding: Boolean = false,
    provideModalSnackbarHost: Boolean = true,
    content: @Composable (dismiss: () -> Unit) -> Unit,
) {
    val currentOnDismiss by rememberUpdatedState(onDismissRequest)
    val currentCanDismiss by rememberUpdatedState(canDismiss)
    val currentOnDismissBlocked by rememberUpdatedState(onDismissBlocked)
    val currentDismissOnBackPress by rememberUpdatedState(properties.dismissOnBackPress)
    val dpadCaptureCoordinator = remember { DpadCaptureCoordinator() }
    val transitionAudio = rememberModalTransitionAudioController(
        playTransitionSound = playTransitionSound,
        canDismiss = canDismiss,
    )
    val handleDismiss: () -> Unit = {
        if (currentCanDismiss) {
            transitionAudio.emitCloseOnce()
            currentOnDismiss()
        } else {
            currentOnDismissBlocked?.invoke()
        }
    }
    val softKeyRegistry = LocalSoftKeyRegistry.current
    val defaultDialogCloseLabel = viewerStringResource("shell_soft_key_close", "Close")
    val resolvedSoftKeyRight = softKeyRight ?: if (canDismiss) {
        SoftKeyAction(
            label = defaultDialogCloseLabel,
            sound = null, // ui-audio-primitive: handleDismiss emits dialog close transition audio
            allowDuringTextInput = true,
            onInvoke = handleDismiss,
        )
    } else {
        null
    }

    val hostImeVisible = rememberEffectiveImeVisible()
    val hostInputMode = LocalInputModeManager.current.inputMode
    RegisterBackdropBlurOverlay(enabled = blurBackdrop)
    // ui-audio-primitive: ThemedDialog wraps Compose Dialog with dialog open/close audio
    Dialog(
        onDismissRequest = {
            if (!dpadCaptureCoordinator.tryExitActiveCapture()) {
                handleDismiss()
            }
        },
        properties = properties,
    ) {
        val dialogInputModeManager = LocalInputModeManager.current
        LaunchedEffect(hostInputMode) {
            if (hostInputMode == InputMode.Keyboard) {
                dialogInputModeManager.requestInputMode(InputMode.Keyboard)
            }
        }
        if (registerSoftKeys) {
            RegisterSoftKeys(
                left = softKeyLeft,
                center = softKeyCenter,
                right = resolvedSoftKeyRight,
                priority = SoftKeyPriority.MODAL,
            )
        }
        SyncDialogWindowSystemBars()
        SyncDialogWindowDimBehind(dimBehind = dimBehind)
        val modalSnackbarHostState = if (provideModalSnackbarHost) {
            rememberModalSnackbarHostState()
        } else {
            null
        }
        ProvideModalBackPressedDispatcherOwner { dialogBackDispatcher ->
            val providedLocals = listOfNotNull(
                LocalDpadCaptureCoordinator provides dpadCaptureCoordinator,
                LocalHostImeVisible provides hostImeVisible,
                LocalInsideModalWindow provides true,
                modalSnackbarHostState?.let { LocalSnackbarHostState provides it },
                LocalEmbeddedInPanelSpine provides false,
                LocalPanelSpineHeaderHeightReporter provides null,
            ).toTypedArray()
            CompositionLocalProvider(*providedLocals) {
                ProvideStandaloneModalSurfaceScope {
                    ProvideModalTransitionAudioScope(transitionAudio) {
                        val dialogView = LocalView.current
                        val imeVisible = rememberEffectiveImeVisible()
                        val renderSoftKeyBar = showSoftKeyBar &&
                            LocalKeypadMode.current.isKeypadActive &&
                            !imeVisible
                        // ui-audio-primitive: modal dialog primitive dispatches transition close audio via handleDismiss
                        val keyDispatchModifier = Modifier.onPreviewKeyEvent { keyEvent ->
                            dispatchModalPreviewKeyEvent(
                                keyEvent = keyEvent,
                                softKeyRegistry = softKeyRegistry,
                                focusedView = dialogView,
                                isImeVisible = imeVisible,
                                dpadCaptureCoordinator = dpadCaptureCoordinator,
                                backDispatcher = dialogBackDispatcher,
                                canDismissOnBack = currentDismissOnBackPress || !currentCanDismiss,
                                shouldDismissOnEscape = { key, type ->
                                    shouldRouteOverlayEscapeToDismissHandler(
                                        key = key,
                                        type = type,
                                        dismissOnBackPress = currentDismissOnBackPress,
                                        canDismiss = currentCanDismiss,
                                    )
                                },
                                onDismiss = handleDismiss,
                            )
                        }
                        val rootModifier = if (paneTitle.isNotBlank()) {
                            Modifier
                                .accessibleOverlayPane(paneTitle)
                                .then(keyDispatchModifier)
                        } else {
                            keyDispatchModifier
                        }
                        val safeAreaModifier = when {
                            !applySafeAreaInsets -> Modifier

                            renderSoftKeyBar -> Modifier.safeAreaChromePadding(
                                WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
                            )

                            else -> Modifier.safeAreaChromePadding()
                        }
                        val insetModifier = safeAreaModifier.then(
                            if (applyImePadding) Modifier.imePadding() else Modifier,
                        )
                        val modalSnackbarOverlay: (@Composable BoxScope.() -> Unit)? = modalSnackbarHostState?.let { hostState ->
                            {
                                Box(
                                    modifier = Modifier
                                        .matchParentSize()
                                        .then(if (applyImePadding) Modifier.imePadding() else Modifier),
                                    contentAlignment = Alignment.BottomCenter,
                                ) {
                                    LinkpointSnackbarHost(
                                        hostState = hostState,
                                        windowInsets = if (applySafeAreaInsets || renderSoftKeyBar) {
                                            WindowInsets(0, 0, 0, 0)
                                        } else {
                                            safeSnackbarInsets()
                                        },
                                        modifier = Modifier.testTag("modal_snackbar_host"),
                                    )
                                }
                            }
                        }
                        if (hingeSafe) {
                            HingeSafeModalFrame(
                                modifier = rootModifier,
                                paneContentAlignment = paneContentAlignment,
                                fillWindowWhenUnconstrained = false,
                                onScrimClick = if (properties.dismissOnClickOutside) {
                                    {
                                        if (currentCanDismiss || currentOnDismissBlocked != null) {
                                            handleDismiss()
                                        }
                                    }
                                } else {
                                    null
                                },
                                paneTestTag = paneTestTag,
                            ) { safePane ->
                                // Keep a single stable Column -> Box tree inside HingeSafeModalFrame so
                                // toggling ModalSoftKeyBar visibility on IME open/close never detaches
                                // FocusTargetNode or TextInputSession while bounding ModalSoftKeyBar to
                                // the hinge-safe modal pane.
                                Column(
                                    modifier = if (safePane.isConstrained) Modifier.fillMaxSize() else Modifier,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .weight(1f, fill = safePane.isConstrained)
                                            .then(if (safePane.isConstrained) Modifier.fillMaxWidth() else Modifier),
                                        contentAlignment = if (safePane.isConstrained) {
                                            paneContentAlignment
                                        } else {
                                            Alignment.TopStart
                                        },
                                    ) {
                                        Box(
                                            modifier = insetModifier.then(
                                                if (safePane.isConstrained && properties.dismissOnClickOutside) {
                                                    Modifier.pointerInput(Unit) {
                                                        // ui-audio-quiet: consumes interior dialog taps so backdrop scrim does not dismiss
                                                        detectTapGestures {}
                                                    }
                                                } else {
                                                    Modifier
                                                },
                                            ),
                                        ) {
                                            content(handleDismiss)
                                        }
                                        modalSnackbarOverlay?.invoke(this)
                                    }
                                    if (renderSoftKeyBar) {
                                        ModalSoftKeyBar(
                                            applySystemBarPadding = !properties.decorFitsSystemWindows,
                                            clampToBookLeadingPane = false,
                                        )
                                    }
                                }
                            }
                        } else {
                            // Keep a single stable Column -> Box tree around dialog content so toggling
                            // ModalSoftKeyBar visibility on IME open/close never detaches FocusTargetNode
                            // or TextInputSession.
                            Column(modifier = rootModifier) {
                                Box(modifier = Modifier.weight(1f, fill = false)) {
                                    if (applySafeAreaInsets || applyImePadding) {
                                        Box(modifier = insetModifier) {
                                            content(handleDismiss)
                                        }
                                    } else {
                                        content(handleDismiss)
                                    }
                                    modalSnackbarOverlay?.invoke(this)
                                }
                                if (renderSoftKeyBar) {
                                    ModalSoftKeyBar(
                                        applySystemBarPadding = !properties.decorFitsSystemWindows,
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

/**
 * Shared layout-pack-native modal dialog replacing raw Material 3 `AlertDialog` across Linkpoint.
 *
 * Applies [LocalLinkpointLook] and [panelChromeStyle] (shape, contrast-verified border, pack
 * decorators such as LCARS elbow spines, Win95/Winamp 3D bevels, Pip-Boy corner brackets, and
 * Liquid Glass frosted surfaces with palette overlay tints), activates gated API 31+ `RenderEffect`
 * backdrop blur on underlying 2D Compose container layers when `SurfaceTreatment.FROSTED`,
 * `LocalGlassEffectsEnabled`, and `UiEffectsPolicy` permit (falling back cleanly to procedural
 * frosted fills on API < 31, constrained hardware, or active power/thermal throttling without
 * touching `WorldSurfaceView`), sets TalkBack `paneTitle` and `heading()` semantics, preserves
 * `imePadding()`, and guarantees >= 48dp minimum touch targets on close and footer controls.
 */
@Composable
fun ThemedDialog(
    title: String,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    showCloseButton: Boolean = true,
    closeTestTag: String? = null,
    closeContentDescription: String? = null,
    headerActions: (@Composable () -> Unit)? = null,
    enableReaderTypographyToggle: Boolean = false,
    scrollableBody: Boolean = true,
    compactHeightScrollAdaptive: Boolean = true,
    compactMinBodyHeight: Dp = COMPACT_CHROME_MIN_BODY_HEIGHT_DP,
    compactBodyHeaderReserve: Dp = 0.dp,
    equalWidthButtons: Boolean = false,
    archetype: AdaptiveDialogArchetype = AdaptiveDialogArchetype.STANDARD,
    maxWidth: Dp? = null,
    maxHeight: Dp? = null,
    widthFraction: Float = 0.92f,
    heightFraction: Float? = null,
    applyReadingMeasure: Boolean? = null,
    bodyHorizontalPadding: Dp = Dp.Unspecified,
    fillMaxHeight: Boolean = false,
    paneTitleText: String = title,
    properties: DialogProperties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    playTransitionSound: Boolean = true,
    canDismiss: Boolean = true,
    onDismissBlocked: (() -> Unit)? = null,
    headerFocusRequester: FocusRequester = remember { FocusRequester() },
    restoreFocusRequester: FocusRequester? = null,
    focusKey: Any? = Unit,
    topAccentBarHeight: Dp? = null,
    topAccentBarTestTag: String? = null,
    leadingHeaderContent: (@Composable () -> Unit)? = null,
    softKeyLeft: app.linkpoint.viewer.ui.SoftKeyAction? = null,
    softKeyCenter: app.linkpoint.viewer.ui.SoftKeyAction? = null,
    softKeyRight: app.linkpoint.viewer.ui.SoftKeyAction? = null,
    dismissButton: (@Composable RowScope.() -> Unit)? = null,
    confirmButton: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val resolvedCloseCd = closeContentDescription ?: viewerStringResource("shell_chrome_close_named_cd", "Close %1\$s", title)
    val inheritedLargeType = LocalLargeTypeEnabled.current
    var readerLargeText by rememberSaveable(enableReaderTypographyToggle) {
        mutableStateOf(inheritedLargeType)
    }
    val effectiveHeaderActions: (@Composable () -> Unit)? = if (enableReaderTypographyToggle) {
        {
            ReaderTypographyToggle(
                largeText = readerLargeText,
                onToggle = { readerLargeText = it },
            )
            headerActions?.invoke()
        }
    } else {
        headerActions
    }
    ThemedDialog(
        onDismissRequest = onDismissRequest,
        headerContent = { style, focusRequester, handleDismiss ->
            PanelChromeHeader(
                title = title,
                style = style,
                accentColor = accentColor,
                titleModifier = Modifier.linkpointFocusableHeader(focusRequester),
                hasFocusableHeaderPadding = true,
                subtitle = subtitle,
                onClose = if (showCloseButton) handleDismiss else null,
                closeTestTag = closeTestTag,
                closeContentDescription = resolvedCloseCd,
                closeEnabled = canDismiss || onDismissBlocked != null,
                playCloseSound = !playTransitionSound,
                showDividerAndBelowSubtitle = true,
                headerActions = effectiveHeaderActions,
                topStripHeightOverride = topAccentBarHeight,
                topStripTestTag = topAccentBarTestTag,
                leadingHeaderContent = leadingHeaderContent,
            )
        },
        modifier = modifier,
        accentColor = accentColor,
        scrollableBody = scrollableBody,
        compactHeightScrollAdaptive = compactHeightScrollAdaptive,
        compactMinBodyHeight = compactMinBodyHeight,
        compactBodyHeaderReserve = compactBodyHeaderReserve,
        equalWidthButtons = equalWidthButtons,
        archetype = archetype,
        maxWidth = maxWidth,
        maxHeight = maxHeight,
        widthFraction = widthFraction,
        heightFraction = heightFraction,
        applyReadingMeasure = applyReadingMeasure,
        bodyHorizontalPadding = bodyHorizontalPadding,
        fillMaxHeight = fillMaxHeight,
        paneTitleText = paneTitleText,
        properties = properties,
        playTransitionSound = playTransitionSound,
        canDismiss = canDismiss,
        onDismissBlocked = onDismissBlocked,
        headerFocusRequester = headerFocusRequester,
        restoreFocusRequester = restoreFocusRequester,
        focusKey = focusKey,
        softKeyLeft = softKeyLeft,
        softKeyCenter = softKeyCenter,
        softKeyRight = softKeyRight,
        dismissButton = dismissButton,
        confirmButton = confirmButton,
        content = {
            ReaderTypographyScopedBody(
                enabled = enableReaderTypographyToggle,
                largeText = readerLargeText,
            ) {
                content()
            }
        },
    )
}

/**
 * Shared internal modal shell backing both [ThemedDialog] and [ThemedAlertDialog].
 * Applies layout-pack chrome (`modalChromeTokens`, `themedChromeSurfaceDecoration`,
 * `PanelSpineContainer`), focus lifecycle (`NonModalPanelFocusEffect`), TalkBack pane semantics
 * (`accessibleOverlayPane`), Escape key handling (`shouldDismissOverlayOnKeyEvent`),
 * `safeAreaChromePadding()`, `imePadding()`, optional vertical body scrolling, wrapping footer
 * actions, and single-emission transition audio cues.
 */
@Composable
fun ThemedDialog(
    onDismissRequest: () -> Unit,
    headerContent: @Composable (
        style: PanelChromeStyle,
        headerFocusRequester: FocusRequester,
        handleDismiss: () -> Unit,
    ) -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    shape: Shape? = null,
    containerColor: Color = Color.Unspecified,
    contentColor: Color = Color.Unspecified,
    tonalElevation: Dp = Dp.Unspecified,
    scrollableBody: Boolean = true,
    compactHeightScrollAdaptive: Boolean = true,
    compactMinBodyHeight: Dp = COMPACT_CHROME_MIN_BODY_HEIGHT_DP,
    compactBodyHeaderReserve: Dp = 0.dp,
    equalWidthButtons: Boolean = false,
    archetype: AdaptiveDialogArchetype = AdaptiveDialogArchetype.STANDARD,
    maxWidth: Dp? = null,
    maxHeight: Dp? = null,
    widthFraction: Float = 0.92f,
    heightFraction: Float? = null,
    applyReadingMeasure: Boolean? = null,
    bodyHorizontalPadding: Dp = Dp.Unspecified,
    fillMaxHeight: Boolean = false,
    paneTitleText: String = "",
    properties: DialogProperties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    playTransitionSound: Boolean = true,
    canDismiss: Boolean = true,
    onDismissBlocked: (() -> Unit)? = null,
    headerFocusRequester: FocusRequester = remember { FocusRequester() },
    restoreFocusRequester: FocusRequester? = null,
    focusKey: Any? = Unit,
    softKeyLeft: app.linkpoint.viewer.ui.SoftKeyAction? = null,
    softKeyCenter: app.linkpoint.viewer.ui.SoftKeyAction? = null,
    softKeyRight: app.linkpoint.viewer.ui.SoftKeyAction? = null,
    dismissButton: (@Composable RowScope.() -> Unit)? = null,
    confirmButton: (@Composable RowScope.() -> Unit)? = null,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val pack = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val resolvedLook = LocalLinkpointLook.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val density = LocalDensity.current
    val containerSize = LocalWindowInfo.current.containerSize
    val windowWidthDp = with(density) { containerSize.width.toDp() }
    val windowHeightDp = with(density) { containerSize.height.toDp() }
    val currentOnDismiss by rememberUpdatedState(onDismissRequest)
    val currentCanDismiss by rememberUpdatedState(canDismiss)
    val currentOnDismissBlocked by rememberUpdatedState(onDismissBlocked)
    val currentDismissOnBackPress by rememberUpdatedState(properties.dismissOnBackPress)
    val dpadCaptureCoordinator = remember { DpadCaptureCoordinator() }
    val transitionAudio = rememberModalTransitionAudioController(
        playTransitionSound = playTransitionSound,
        canDismiss = canDismiss,
    )
    val handleDismiss: () -> Unit = {
        if (currentCanDismiss) {
            transitionAudio.emitCloseOnce()
            currentOnDismiss()
        } else {
            currentOnDismissBlocked?.invoke()
        }
    }
    val tokens = modalChromeTokens(
        pack = pack,
        accentColor = accentColor,
        colorScheme = cs,
        typography = MaterialTheme.typography,
        extra = lp,
        resolvedLook = resolvedLook,
        glassEnabled = glassEnabled,
    )
    val style = tokens.panelStyle
    val resolvedShape = shape ?: tokens.dialogShape
    val resolvedSurfaceColor = if (containerColor != Color.Unspecified) containerColor else tokens.surfaceColor
    val resolvedContentColor = if (contentColor != Color.Unspecified) contentColor else tokens.contentColor
    val softKeyRegistry = app.linkpoint.viewer.ui.LocalSoftKeyRegistry.current
    val resolvedSoftKeyRight = softKeyRight ?: if (canDismiss) {
        app.linkpoint.viewer.ui.SoftKeyAction(
            label = viewerStringResource("shell_soft_key_close", "Close"),
            sound = null, // ui-audio-primitive: handleDismiss emits dialog close transition audio
            allowDuringTextInput = true,
            onInvoke = handleDismiss,
        )
    } else {
        null
    }
    val hostInputModeManager = LocalInputModeManager.current
    val hostImeVisible = rememberEffectiveImeVisible()
    RegisterBackdropBlurOverlay()
    // ui-audio-primitive: ThemedAlertDialog wraps Compose Dialog with dialog open/close audio
    Dialog(
        onDismissRequest = {
            if (!dpadCaptureCoordinator.tryExitActiveCapture()) {
                handleDismiss()
            }
        },
        properties = properties,
    ) {
        app.linkpoint.viewer.ui.RegisterSoftKeys(
            left = softKeyLeft,
            center = softKeyCenter,
            right = resolvedSoftKeyRight,
            priority = SoftKeyPriority.MODAL,
        )
        SyncDialogWindowSystemBars()
        val modalSnackbarHostState = rememberModalSnackbarHostState()
        ProvideModalBackPressedDispatcherOwner { dialogBackDispatcher ->
            CompositionLocalProvider(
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
                        HingeSafeModalFrame(
                            paneContentAlignment = Alignment.Center,
                            fillWindowWhenUnconstrained = false,
                            onScrimClick = if (properties.dismissOnClickOutside) {
                                {
                                    if (currentCanDismiss || currentOnDismissBlocked != null) {
                                        handleDismiss()
                                    }
                                }
                            } else {
                                null
                            },
                            paneTestTag = "hinge_safe_dialog_pane",
                        ) { safePane ->
                            val adaptiveDialogSpec = resolveAdaptiveDialogSpec(
                                windowWidthDp = windowWidthDp,
                                archetype = archetype,
                                windowHeightDp = windowHeightDp,
                                safePaneWidthDp = if (safePane.isConstrained) safePane.paneWidthDp else Dp.Unspecified,
                                safePaneHeightDp = if (safePane.isConstrained) safePane.paneHeightDp else Dp.Unspecified,
                            )
                            // Clamp width/height to viewport or safe pane so tall modals keep scrim margin.
                            val (resolvedMaxWidth, resolvedMaxHeight) = resolveThemedDialogViewportBounds(
                                adaptiveDialogSpec = adaptiveDialogSpec,
                                windowWidthDp = windowWidthDp,
                                windowHeightDp = windowHeightDp,
                                maxWidth = maxWidth,
                                maxHeight = maxHeight,
                                widthFraction = widthFraction,
                                heightFraction = heightFraction,
                                applyReadingMeasure = applyReadingMeasure,
                                lookMeasure = resolvedLook.measure,
                                safePane = safePane,
                            )
                            val dialogPad = pack.spacingUnit.coerceIn(12.dp, 20.dp)
                            val dialogView = LocalView.current
                            val imeVisible = rememberEffectiveImeVisible()
                            val baseModifier = modifier
                                .onFocusChanged { panelHasFocus = it.hasFocus }
                                .safeAreaChromePadding()
                                .then(if (resolvedMaxWidth != Dp.Unspecified) Modifier.widthIn(max = resolvedMaxWidth) else Modifier)
                                .fillMaxWidth()
                                .then(
                                    when {
                                        fillMaxHeight -> Modifier.fillMaxHeight()
                                        resolvedMaxHeight != Dp.Unspecified -> Modifier.heightIn(max = resolvedMaxHeight)
                                        else -> Modifier
                                    },
                                )
                                .imePadding()
                                .then(
                                    if (safePane.isConstrained) {
                                        Modifier.pointerInput(Unit) {
                                            // ui-audio-quiet: consumes interior alert dialog taps so backdrop scrim does not dismiss
                                            detectTapGestures {}
                                        }
                                    } else {
                                        Modifier
                                    },
                                )
                                .accessibleOverlayPane(paneTitleText)
                                // ui-audio-primitive: alert dialog primitive dispatches transition close audio via handleDismiss
                                .onPreviewKeyEvent { keyEvent ->
                                    dispatchModalPreviewKeyEvent(
                                        keyEvent = keyEvent,
                                        softKeyRegistry = softKeyRegistry,
                                        focusedView = dialogView,
                                        isImeVisible = imeVisible,
                                        dpadCaptureCoordinator = dpadCaptureCoordinator,
                                        backDispatcher = dialogBackDispatcher,
                                        canDismissOnBack = currentDismissOnBackPress || !currentCanDismiss,
                                        shouldDismissOnEscape = { key, type ->
                                            shouldRouteOverlayEscapeToDismissHandler(
                                                key = key,
                                                type = type,
                                                dismissOnBackPress = currentDismissOnBackPress,
                                                canDismiss = currentCanDismiss,
                                            )
                                        },
                                        onDismiss = handleDismiss,
                                    )
                                }

                            val frameContainerColor = if (containerColor != Color.Unspecified && containerColor.alpha >= 1f) {
                                containerColor
                            } else {
                                tokens.opaqueSurfaceRef
                            }
                            val decorationKind = resolveChromeSurfaceDecorationKind(
                                pack = pack,
                                hasContainerColorOverride = resolvedSurfaceColor != Color.Transparent,
                                glassEnabled = glassEnabled,
                                highContrast = resolvedLook.highContrast,
                                inFrostedHost = false,
                            )
                            val elevation = chromeElevationFor(
                                shadowPolicy = style.shadowPolicy,
                                elevatedShadow = 12.dp,
                                bevelShadow = 3.dp,
                                isTransparentSurface = resolvedSurfaceColor == Color.Transparent,
                                flatOverlayChrome = style.flatOverlayChrome,
                                suppressTonalElevation = style.suppressTonalElevation,
                            )
                            val porcelainOwnsFill = decorationKind == ChromeSurfaceDecorationKind.AQUA_PORCELAIN &&
                                resolvedSurfaceColor != Color.Transparent
                            val decoratedModifier = baseModifier
                                .then(
                                    if (porcelainOwnsFill && elevation.shadow > 0.dp) {
                                        Modifier.shadow(elevation = elevation.shadow, shape = resolvedShape, clip = false)
                                    } else {
                                        Modifier
                                    },
                                )
                                .rememberThemedChromeSurfaceDecoration(
                                    pack = pack,
                                    accentColor = accentColor,
                                    colorScheme = cs,
                                    glassAlpha = 0.88f,
                                    containerColorOverride = resolvedSurfaceColor.takeIf { it != Color.Transparent },
                                    drawRim = tokens.border == null,
                                    glassEnabled = glassEnabled,
                                    topSurfaceColor = style.headerBackground.takeIf { it != Color.Unspecified && it != Color.Transparent },
                                    frameContainerColor = frameContainerColor,
                                    frameSurfaceBackground = frameContainerColor,
                                    paintPorcelainBaseFill = porcelainOwnsFill,
                                    allowFrostedBackdropInHost = true,
                                )

                            val dialogColumn: @Composable (Modifier) -> Unit = { colModifier ->
                                val hasFooter = dismissButton != null || confirmButton != null
                                val parentHeaderHeightReporter = LocalPanelSpineHeaderHeightReporter.current
                                var measuredHeaderHeightPx by remember { mutableIntStateOf(0) }
                                var childReportedHeaderHeightPx by remember { mutableStateOf<Int?>(null) }
                                var measuredFooterHeightPx by remember { mutableIntStateOf(0) }
                                val bodyScrollState = rememberScrollState()
                                val childHeaderHeightReporter: ((Int) -> Unit)? = remember(parentHeaderHeightReporter) {
                                    parentHeaderHeightReporter?.let { parentReporter ->
                                        { heightPx ->
                                            if (heightPx > 0) {
                                                childReportedHeaderHeightPx = heightPx
                                                parentReporter(heightPx)
                                            } else {
                                                childReportedHeaderHeightPx = null
                                                parentReporter(measuredHeaderHeightPx)
                                            }
                                        }
                                    }
                                }
                                SideEffect {
                                    parentHeaderHeightReporter?.invoke(childReportedHeaderHeightPx ?: measuredHeaderHeightPx)
                                }
                                val dialogTopStripBorderInset = ((tokens.border?.width ?: 0.dp) - style.outerPadding).coerceAtLeast(0.dp)
                                val dialogTopStripSurfaceBg = resolvedSurfaceColor.takeIf { it.alpha > 0f } ?: frameContainerColor
                                val measuredHeaderSlot: @Composable () -> Unit = {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .onSizeChanged { size ->
                                                measuredHeaderHeightPx = size.height
                                                if (childReportedHeaderHeightPx == null) {
                                                    parentHeaderHeightReporter?.invoke(size.height)
                                                }
                                            },
                                    ) {
                                        CompositionLocalProvider(
                                            LocalPanelSpineHeaderHeightReporter provides childHeaderHeightReporter,
                                            LocalChromeTopStripHostMetrics provides ChromeTopStripHostMetrics(
                                                outerBorderThickness = dialogTopStripBorderInset,
                                                surfaceBackground = dialogTopStripSurfaceBg,
                                            ),
                                        ) {
                                            headerContent(style, headerFocusRequester, handleDismiss)
                                        }
                                    }
                                }
                                val measuredFooterSlot: (@Composable () -> Unit)? = if (hasFooter) {
                                    {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .onSizeChanged { measuredFooterHeightPx = it.height },
                                        ) {
                                            val footerChrome = resolveThemedDialogFooterChrome(
                                                tokens = resolvedLook.dialogFooterChrome,
                                                colorScheme = cs,
                                                chromeProfile = resolvedLook.chromeProfile,
                                            )
                                            if (footerChrome.showDivider) {
                                                ThemedDialogFooterDivider(
                                                    resolvedLook = resolvedLook,
                                                    dividerTestTag = footerChrome.dividerTestTag,
                                                    opaqueSurfaceRef = tokens.opaqueSurfaceRef,
                                                    accentColor = accentColor,
                                                )
                                            }
                                            val footerSpacing = if (equalWidthButtons) 10.dp else 8.dp
                                            ThemedFlowActionRow(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .testTag(THEMED_DIALOG_FOOTER_ACTION_ROW_TAG)
                                                    .then(
                                                        if (footerChrome.backgroundColor != Color.Transparent) {
                                                            Modifier.background(footerChrome.backgroundColor)
                                                        } else {
                                                            Modifier
                                                        },
                                                    )
                                                    .padding(
                                                        PaddingValues(
                                                            start = dialogPad + footerChrome.horizontalInsetOffset,
                                                            end = dialogPad + footerChrome.horizontalInsetOffset,
                                                            top = (dialogPad * 0.5f).coerceAtLeast(LocalLinkpointDensity.current.compactSpacing),
                                                            bottom = dialogPad,
                                                        ),
                                                    ),
                                                horizontalSpacing = footerSpacing,
                                                verticalSpacing = 8.dp,
                                                horizontalArrangement = Arrangement.spacedBy(footerSpacing, Alignment.End),
                                            ) {
                                                dismissButton?.invoke(this)
                                                confirmButton?.invoke(this)
                                            }
                                        }
                                    }
                                } else {
                                    null
                                }
                                val bodySlot: @Composable ColumnScope.(Boolean, Boolean) -> Unit = { enableBodyScroll, applyWeight ->
                                    if (content != null) {
                                        val resolvedBodyHorizontalPad = if (bodyHorizontalPadding != Dp.Unspecified) {
                                            bodyHorizontalPadding
                                        } else {
                                            dialogPad
                                        }
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .then(if (applyWeight) Modifier.weight(1f, fill = fillMaxHeight) else Modifier)
                                                .then(if (enableBodyScroll) Modifier.verticalScroll(bodyScrollState) else Modifier)
                                                .padding(
                                                    horizontal = resolvedBodyHorizontalPad,
                                                    vertical = if (pack.look.head == HeadStyle.SWEEP) {
                                                        resolvedLook.lcars.dialogSweepBodyVerticalPadding
                                                    } else {
                                                        dialogPad
                                                    },
                                                ),
                                            verticalArrangement = Arrangement.spacedBy(style.bodySpacing),
                                        ) {
                                            CompositionLocalProvider(LocalPanelHeaderFocusRequester provides null) {
                                                content()
                                            }
                                        }
                                    }
                                }
                                Column(
                                    modifier = colModifier.then(
                                        if (style.outerPadding > 0.dp) Modifier.padding(style.outerPadding) else Modifier,
                                    ),
                                ) {
                                    ModalSnackbarContainer(
                                        hostState = modalSnackbarHostState,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .weight(1f, fill = fillMaxHeight),
                                    ) {
                                        BoxWithConstraints(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .then(if (fillMaxHeight) Modifier.fillMaxHeight() else Modifier),
                                        ) {
                                            val baseMinBodyHeight = resolveEffectiveCompactMinBodyHeight(
                                                compactMinBodyHeight = compactMinBodyHeight,
                                                compactBodyHeaderReserve = compactBodyHeaderReserve,
                                            )
                                            val effectiveMinBodyHeight = if (scrollableBody) {
                                                baseMinBodyHeight
                                            } else {
                                                baseMinBodyHeight * currentEffectiveFontScale().coerceAtLeast(1f)
                                            }
                                            val minBodyHeightPx = with(LocalDensity.current) { effectiveMinBodyHeight.roundToPx() }
                                            val effectiveFooterHeightPx = if (hasFooter) measuredFooterHeightPx else 0
                                            val hasBoundedHeight = constraints.hasBoundedHeight
                                            val rawShouldUnpinChrome = compactHeightScrollAdaptive &&
                                                content != null &&
                                                hasBoundedHeight &&
                                                (measuredHeaderHeightPx > 0 || effectiveFooterHeightPx > 0) &&
                                                (constraints.maxHeight - measuredHeaderHeightPx - effectiveFooterHeightPx) < minBodyHeightPx
                                            val shouldUnpinChrome = rememberLatchedCompactScroll(
                                                rawEnabled = rawShouldUnpinChrome,
                                                canLatch = compactHeightScrollAdaptive && content != null && hasBoundedHeight,
                                            )
                                            val inheritedUnifiedScroll = LocalCompactChromeUnifiedScroll.current
                                            val isUnifiedScroll = inheritedUnifiedScroll || shouldUnpinChrome
                                            val effectiveAdaptiveDialogSpec = if (isUnifiedScroll && adaptiveDialogSpec.twoColumn) {
                                                adaptiveDialogSpec.copy(twoColumn = false)
                                            } else {
                                                adaptiveDialogSpec
                                            }
                                            CompositionLocalProvider(
                                                LocalCompactChromeUnifiedScroll provides isUnifiedScroll,
                                                LocalAdaptiveDialogSpec provides effectiveAdaptiveDialogSpec,
                                            ) {
                                                // Keep a single stable Column slot so IME-induced height changes
                                                // crossing shouldUnpinChrome never detach dialog text fields.
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .then(if (fillMaxHeight) Modifier.fillMaxHeight() else Modifier)
                                                        .then(if (shouldUnpinChrome) Modifier.verticalScroll(bodyScrollState) else Modifier),
                                                ) {
                                                    measuredHeaderSlot()
                                                    bodySlot(
                                                        !shouldUnpinChrome && scrollableBody && hasBoundedHeight,
                                                        !shouldUnpinChrome,
                                                    )
                                                    measuredFooterSlot?.invoke()
                                                }
                                            }
                                        }
                                    }

                                    ModalSoftKeyBar(applySystemBarPadding = false)
                                }
                            }

                            val resolvedTonalElevation = if (tonalElevation != Dp.Unspecified) {
                                tonalElevation
                            } else {
                                elevation.tonal
                            }
                            val dialogTonalTier = resolveTonalSurfaceTier(
                                containerColor = frameContainerColor,
                                colorScheme = cs,
                                fallback = LocalTonalContainerTier.current,
                            )
                            ThemedDialogDecoratedSurface(
                                modifier = decoratedModifier.applyDialogOverlayEntryMotion(rememberThemedDialogOverlayEntryMotion()),
                                shape = resolvedShape,
                                porcelainOwnsFill = porcelainOwnsFill,
                                resolvedSurfaceColor = resolvedSurfaceColor,
                                resolvedContentColor = resolvedContentColor,
                                border = tokens.border,
                                resolvedTonalElevation = resolvedTonalElevation,
                                shadowElevation = elevation.shadow,
                                dialogTonalTier = dialogTonalTier,
                                decorationKind = decorationKind,
                                glassEnabled = glassEnabled,
                                spine = style.spine,
                                accentColor = accentColor,
                                content = dialogColumn,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ThemedDialogFooterDivider(
    resolvedLook: app.linkpoint.viewer.theme.ResolvedLook,
    dividerTestTag: String?,
    opaqueSurfaceRef: Color,
    accentColor: Color,
) {
    val lp = LocalLinkpoint.current
    when (resolvedLook.dialogFooterChrome.dividerKind) {
        DialogFooterDividerKind.EDITORIAL -> {
            val footerRule = resolveThemedDividerStyle(
                look = resolvedLook,
                style = ThemedDividerStyle.DOUBLE_EDITORIAL,
                surfaceColor = opaqueSurfaceRef,
                highContrast = resolvedLook.highContrast,
            )
            ThemedHorizontalDivider(
                modifier = dividerTestTag?.let { Modifier.testTag(it) } ?: Modifier,
                thickness = footerRule.thickness,
                color = footerRule.color,
                style = ThemedDividerStyle.DOUBLE_EDITORIAL,
                surfaceColor = opaqueSurfaceRef,
            )
        }

        DialogFooterDividerKind.ART_DECO_RULE -> {
            ArtDecoRuleHeaderDivider(
                modifier = dividerTestTag?.let { Modifier.testTag(it) } ?: Modifier,
                metallic = lp.metallic,
                fallbackAccent = accentColor,
                showSteppedTicks = true,
                surfaceBackground = opaqueSurfaceRef,
            )
        }

        DialogFooterDividerKind.CYBERPUNK_RULE -> {
            CyberpunkTelemetryHeaderRule(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .then(dividerTestTag?.let { Modifier.testTag(it) } ?: Modifier),
                accentColor = accentColor,
                surfaceBackground = opaqueSurfaceRef,
            )
        }

        DialogFooterDividerKind.STARGATE_RULE -> {
            StargateTacticalFooterRule(
                modifier = dividerTestTag?.let { Modifier.testTag(it) } ?: Modifier,
                accentColor = accentColor,
                surfaceBackground = opaqueSurfaceRef,
                highContrast = resolvedLook.highContrast,
            )
        }

        else -> {
            val footerRule = resolveThemedDividerStyle(
                look = resolvedLook,
                style = ThemedDividerStyle.SINGLE,
                surfaceColor = opaqueSurfaceRef,
                highContrast = resolvedLook.highContrast,
            )
            ThemedHorizontalDivider(
                modifier = dividerTestTag?.let { Modifier.testTag(it) } ?: Modifier,
                thickness = footerRule.thickness,
                color = footerRule.color,
            )
        }
    }
}

@Composable
private fun ThemedDialogDecoratedSurface(
    modifier: Modifier,
    shape: Shape,
    porcelainOwnsFill: Boolean,
    resolvedSurfaceColor: Color,
    resolvedContentColor: Color,
    border: BorderStroke?,
    resolvedTonalElevation: Dp,
    shadowElevation: Dp,
    dialogTonalTier: TonalSurfaceTier,
    decorationKind: ChromeSurfaceDecorationKind,
    glassEnabled: Boolean,
    spine: PanelSpineStyle,
    accentColor: Color,
    content: @Composable (Modifier) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val pack = LocalLinkpointLayout.current
    val showPipBoyCrtScanlines = pack.navChrome == NavChrome.PIP_BOY && LocalCrtEffectsEnabled.current
    Surface(
        modifier = modifier,
        shape = shape,
        color = if (porcelainOwnsFill) Color.Transparent else resolvedSurfaceColor,
        contentColor = resolvedContentColor,
        border = border,
        tonalElevation = if (porcelainOwnsFill) 0.dp else resolvedTonalElevation,
        shadowElevation = if (porcelainOwnsFill) 0.dp else shadowElevation,
    ) {
        Box(propagateMinConstraints = true) {
            val glossContainerColor = resolvedSurfaceColor.takeIf { it != Color.Transparent }
                ?: cs.surfaceContainerHigh
            CompositionLocalProvider(
                LocalTonalContainerTier provides dialogTonalTier,
                LocalAeroGlossHost provides (decorationKind == ChromeSurfaceDecorationKind.GLOSS && glassEnabled),
            ) {
                FrostedBackdropScope(
                    active = decorationKind == ChromeSurfaceDecorationKind.FROSTED,
                    containerTint = cs.surfaceContainerHigh,
                    rawContentColor = resolvedContentColor,
                    glassAlpha = 0.88f,
                    refractionStrength = 0.95f,
                ) {
                    GlossedBackdropScope(
                        active = decorationKind == ChromeSurfaceDecorationKind.GLOSS,
                        containerColor = glossContainerColor,
                        rawContentColor = resolvedContentColor,
                        containerAlpha = glossContainerColor.alpha,
                    ) {
                        PanelSpineContainer(
                            spine = spine,
                            accentColor = accentColor,
                            content = content,
                        )
                    }
                }
            }
            if (showPipBoyCrtScanlines) {
                CrtScanlineOverlay(
                    modifier = Modifier
                        .matchParentSize()
                        .clip(shape),
                    enabled = true,
                )
            }
        }
    }
}

/**
 * Synchronizes an embedded [WebView] canvas with the active theme surface so initial
 * page loads, reloads, and runtime theme switches paint with [surfaceColor] instead of
 * flashing pure white. When the runtime WebView supports [WebViewFeature.ALGORITHMIC_DARKENING],
 * toggles algorithmic darkening to match [isDark].
 */
fun applyThemedWebViewSurface(
    webView: WebView,
    surfaceColor: Color,
    isDark: Boolean,
) = applyThemedWebViewSurfaceInternal(
    webView = webView,
    surfaceColor = surfaceColor,
    isDark = isDark,
)

fun applyThemedWebViewSurfaceInternal(
    webView: WebView,
    surfaceColor: Color,
    isDark: Boolean,
    isAlgorithmicDarkeningSupported: () -> Boolean = {
        WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)
    },
    setAlgorithmicDarkeningAllowed: (WebSettings, Boolean) -> Unit = { settings, allowed ->
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, allowed)
        }
    },
) {
    webView.setBackgroundColor(surfaceColor.toArgb())
    val _ = runCatching {
        if (isAlgorithmicDarkeningSupported()) {
            setAlgorithmicDarkeningAllowed(webView.settings, isDark)
        }
    }.onFailure { throwable ->
        if (throwable is CancellationException) throw throwable
    }
}
