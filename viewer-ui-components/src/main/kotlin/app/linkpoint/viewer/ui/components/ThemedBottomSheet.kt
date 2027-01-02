package app.linkpoint.viewer.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalTonalContainerTier
import app.linkpoint.viewer.theme.RegisterBackdropBlurOverlay
import app.linkpoint.viewer.theme.SyncDialogWindowSystemBars
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.resolveTonalSurfaceTier
import app.linkpoint.viewer.ui.ModalSoftKeyBar
import app.linkpoint.viewer.ui.rememberEffectiveImeVisible
import app.linkpoint.viewer.ui.safeAreaChromeInsets
import app.linkpoint.viewer.ui.safeAreaChromePadding
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Shared layout-pack-native modal bottom sheet with [ThemedToolPanel] chrome replacing raw
 * Material 3 `ModalBottomSheet` across Linkpoint.
 *
 * Wraps [ModalBottomSheet] with a transparent outer container (`containerColor = Color.Transparent`,
 * `dragHandle = null`), renders a pack-matched top shape, contrast-verified border, pack-native
 * [ThemedSheetDragHandle], and [ThemedToolPanel] chrome while preserving `safeBottomBarPadding()`,
 * `imePadding()`, and non-blank TalkBack `paneTitle` semantics.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThemedBottomSheet(
    onDismissRequest: () -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    sheetState: SheetState? = null,
    titleTestTag: String? = null,
    subtitle: String? = null,
    subtitleTestTag: String? = null,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    onClose: (() -> Unit)? = onDismissRequest,
    closeTestTag: String? = null,
    closeContentDescription: String? = null,
    leadingHeaderContent: (@Composable () -> Unit)? = null,
    headerActions: (@Composable () -> Unit)? = null,
    enableReaderTypographyToggle: Boolean = false,
    scrollableBody: Boolean = true,
    compactHeightScrollAdaptive: Boolean = true,
    compactMinBodyHeight: Dp = COMPACT_CHROME_MIN_BODY_HEIGHT_DP,
    compactBodyHeaderReserve: Dp = 0.dp,
    showDragHandle: Boolean = true,
    paneTitleText: String = title,
    playTransitionSound: Boolean = true,
    playHeaderCloseSound: Boolean = !playTransitionSound,
    canDismiss: Boolean = true,
    onDismissBlocked: (() -> Unit)? = null,
    headerFocusRequester: FocusRequester = remember { FocusRequester() },
    restoreFocusRequester: FocusRequester? = null,
    focusKey: Any? = Unit,
    archetype: AdaptiveSheetArchetype = AdaptiveSheetArchetype.DEFAULT,
    scrimTestTag: String? = null,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    ThemedBottomSheetImpl(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = sheetState,
        title = title,
        titleTestTag = titleTestTag,
        subtitle = subtitle,
        subtitleTestTag = subtitleTestTag,
        accentColor = accentColor,
        onClose = onClose,
        closeTestTag = closeTestTag,
        closeContentDescription = closeContentDescription,
        leadingHeaderContent = leadingHeaderContent,
        headerActions = headerActions,
        enableReaderTypographyToggle = enableReaderTypographyToggle,
        scrollableBody = scrollableBody,
        compactHeightScrollAdaptive = compactHeightScrollAdaptive,
        compactMinBodyHeight = compactMinBodyHeight,
        compactBodyHeaderReserve = compactBodyHeaderReserve,
        showDragHandle = showDragHandle,
        paneTitleText = paneTitleText,
        playTransitionSound = playTransitionSound,
        playHeaderCloseSound = playHeaderCloseSound,
        canDismiss = canDismiss,
        onDismissBlocked = onDismissBlocked,
        delegateHeaderFocus = true,
        headerFocusRequester = headerFocusRequester,
        restoreFocusRequester = restoreFocusRequester,
        focusKey = focusKey,
        archetype = archetype,
        scrimTestTag = scrimTestTag,
        footer = footer,
        content = content,
    )
}

/**
 * Shared layout-pack-native modal bottom sheet for custom or inner-[ThemedToolPanel] layouts.
 *
 * Requires a non-null [paneTitleText] so TalkBack always announces the modal sheet pane on open.
 * Set [delegateHeaderFocus] to `true` when the sheet body binds [LocalPanelHeaderFocusRequester]
 * (for example via an inner [ThemedToolPanel] or [linkpointFocusableHeader]) so initial focus lands
 * directly on the visible heading instead of the unlabeled outer wrapper `Column`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThemedBottomSheet(
    onDismissRequest: () -> Unit,
    paneTitleText: String,
    modifier: Modifier = Modifier,
    sheetState: SheetState? = null,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    scrollableBody: Boolean = false,
    compactHeightScrollAdaptive: Boolean = true,
    compactMinBodyHeight: Dp = COMPACT_CHROME_MIN_BODY_HEIGHT_DP,
    compactBodyHeaderReserve: Dp = COMPACT_TITLELESS_SHEET_DEFAULT_HEADER_RESERVE_DP,
    showDragHandle: Boolean = true,
    playTransitionSound: Boolean = true,
    canDismiss: Boolean = true,
    onDismissBlocked: (() -> Unit)? = null,
    delegateHeaderFocus: Boolean = false,
    headerFocusRequester: FocusRequester = remember { FocusRequester() },
    restoreFocusRequester: FocusRequester? = null,
    focusKey: Any? = Unit,
    archetype: AdaptiveSheetArchetype = AdaptiveSheetArchetype.DEFAULT,
    scrimTestTag: String? = null,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    ThemedBottomSheetImpl(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = sheetState,
        title = null,
        titleTestTag = null,
        subtitle = null,
        subtitleTestTag = null,
        accentColor = accentColor,
        onClose = null,
        closeTestTag = null,
        closeContentDescription = null,
        leadingHeaderContent = null,
        headerActions = null,
        enableReaderTypographyToggle = false,
        scrollableBody = scrollableBody,
        compactHeightScrollAdaptive = compactHeightScrollAdaptive,
        compactMinBodyHeight = compactMinBodyHeight,
        compactBodyHeaderReserve = compactBodyHeaderReserve,
        showDragHandle = showDragHandle,
        paneTitleText = paneTitleText,
        playTransitionSound = playTransitionSound,
        playHeaderCloseSound = !playTransitionSound,
        canDismiss = canDismiss,
        onDismissBlocked = onDismissBlocked,
        delegateHeaderFocus = delegateHeaderFocus,
        headerFocusRequester = headerFocusRequester,
        restoreFocusRequester = restoreFocusRequester,
        focusKey = focusKey,
        archetype = archetype,
        scrimTestTag = scrimTestTag,
        footer = footer,
        content = content,
    )
}

// Both platform windows can coexist for a composition while movable content changes owner.
// A delayed platform callback must not dismiss the now-active sheet from the inactive host.
fun sheetHostDismissAction(
    modalHost: Boolean,
    ownsModalSlot: () -> Boolean,
    action: () -> Unit,
): () -> Unit = {
    if (modalHost == ownsModalSlot()) action()
}

/**
 * Remembers a Material 3 [SheetState] whose [confirmValueChange] vetoes swipe-down transitions to
 * [SheetValue.Hidden] whenever [canDismiss] is `false`, invoking [onDismissBlocked] at most once
 * per blocked gesture before any extra [confirmValueChange] predicate runs.
 *
 * Prefer omitting `sheetState` on [ThemedBottomSheet] when programmatic control is unnecessary;
 * when an explicit `sheetState` is required alongside `canDismiss`, use this helper so swipe-down
 * gestures cannot bypass the shell's dismissal guard.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberGuardedThemedBottomSheetState(
    canDismiss: Boolean = true,
    onDismissBlocked: (() -> Unit)? = null,
    skipPartiallyExpanded: Boolean = true,
    confirmValueChange: (SheetValue) -> Boolean = { true },
): SheetState {
    val currentCanDismiss by rememberUpdatedState(canDismiss)
    val currentOnDismissBlocked by rememberUpdatedState(onDismissBlocked)
    val currentConfirmValueChange by rememberUpdatedState(confirmValueChange)
    val coroutineScope = rememberCoroutineScope()
    val blockedByConfirmGuard = remember { booleanArrayOf(false) }
    return rememberModalBottomSheetState(
        skipPartiallyExpanded = skipPartiallyExpanded,
        confirmValueChange = { targetValue ->
            if (targetValue == SheetValue.Hidden && !currentCanDismiss) {
                if (!blockedByConfirmGuard[0]) {
                    blockedByConfirmGuard[0] = true
                    currentOnDismissBlocked?.invoke()
                    val _ = coroutineScope.launch {
                        delay(300L)
                        blockedByConfirmGuard[0] = false
                    }
                }
                false
            } else {
                currentConfirmValueChange(targetValue)
            }
        },
    )
}

private data class SheetSurfaceSlotParams(
    val surfaceModifier: Modifier,
    val displayDragHandle: Boolean,
    val surfaceInsetsModifier: Modifier?,
    val applySurfaceImePadding: Boolean,
    val applyPaneTitle: Boolean,
)

private data class BottomSheetMotionState(
    val alpha: Float,
    val translationX: Float,
    val translationY: Float,
)

private fun Modifier.applyBottomSheetMotion(state: BottomSheetMotionState): Modifier = graphicsLayer {
    alpha = state.alpha
    translationX = state.translationX
    translationY = state.translationY
}

@Composable
private fun rememberBottomSheetMotionState(
    isTrailingSideSheet: Boolean,
): BottomSheetMotionState {
    val motion = rememberEffectiveLinkpointMotion()
    val overlayEntryProgress = remember {
        Animatable(if (motion.isMotionCollapsed) 1f else 0f)
    }
    val sheetSettleProgress = remember {
        Animatable(if (motion.isMotionCollapsed) 1f else 0f)
    }
    LaunchedEffect(motion.isMotionCollapsed) {
        if (motion.isMotionCollapsed) {
            overlayEntryProgress.snapTo(1f)
            sheetSettleProgress.snapTo(1f)
        } else {
            coroutineScope {
                val _ = launch {
                    val _ = overlayEntryProgress.animateTo(
                        targetValue = 1f,
                        animationSpec = motion.overlaySpec(),
                    )
                }
                val _ = launch {
                    val _ = sheetSettleProgress.animateTo(
                        targetValue = 1f,
                        animationSpec = motion.settleSpec(),
                    )
                }
            }
        }
    }
    val effectiveOverlayProgress = if (motion.isMotionCollapsed) 1f else overlayEntryProgress.value
    val effectiveSettleProgress = if (motion.isMotionCollapsed) 1f else sheetSettleProgress.value
    val settleOffsetPx = with(LocalDensity.current) {
        (if (motion.isExpressiveActive) 24.dp else 16.dp).toPx()
    }
    val offsetPx = if (motion.isMotionCollapsed) 0f else (1f - effectiveSettleProgress) * settleOffsetPx
    return BottomSheetMotionState(
        alpha = effectiveOverlayProgress.coerceIn(0f, 1f),
        translationX = if (isTrailingSideSheet) offsetPx else 0f,
        translationY = if (isTrailingSideSheet) 0f else offsetPx,
    )
}

@Composable
private fun rememberAnimatedSheetScrimColor(
    presentation: AdaptiveSheetPresentation,
    archetype: AdaptiveSheetArchetype,
    scrimBaseColor: Color,
    forceScrimFallback: Boolean,
): Color {
    val targetColor = when (presentation) {
        AdaptiveSheetPresentation.BOTTOM_SHEET -> scrimBaseColor.copy(alpha = 0.55f)

        AdaptiveSheetPresentation.TRAILING_SIDE_SHEET,
        AdaptiveSheetPresentation.CENTERED_MODAL,
        -> adaptiveSheetScrimColorFor(
            archetype = archetype,
            scrimBaseColor = scrimBaseColor,
            forceScrimFallback = forceScrimFallback,
        )
    }
    val motion = rememberEffectiveLinkpointMotion()
    val animatedColor by animateColorAsState(
        targetValue = targetColor,
        animationSpec = remember(motion) { motion.overlaySpec<Color>() },
        label = "themed_bottom_sheet_scrim",
    )
    return if (motion.isMotionCollapsed) targetColor else animatedColor
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ThemedBottomSheetImpl(
    onDismissRequest: () -> Unit,
    modifier: Modifier,
    sheetState: SheetState?,
    title: String?,
    titleTestTag: String?,
    subtitle: String?,
    subtitleTestTag: String?,
    accentColor: Color,
    onClose: (() -> Unit)?,
    closeTestTag: String?,
    closeContentDescription: String?,
    leadingHeaderContent: (@Composable () -> Unit)?,
    headerActions: (@Composable () -> Unit)?,
    enableReaderTypographyToggle: Boolean,
    scrollableBody: Boolean,
    compactHeightScrollAdaptive: Boolean,
    compactMinBodyHeight: Dp,
    compactBodyHeaderReserve: Dp,
    showDragHandle: Boolean,
    paneTitleText: String,
    playTransitionSound: Boolean,
    playHeaderCloseSound: Boolean,
    canDismiss: Boolean,
    onDismissBlocked: (() -> Unit)?,
    delegateHeaderFocus: Boolean,
    headerFocusRequester: FocusRequester,
    restoreFocusRequester: FocusRequester?,
    focusKey: Any?,
    archetype: AdaptiveSheetArchetype,
    scrimTestTag: String?,
    footer: (@Composable ColumnScope.() -> Unit)?,
    content: @Composable ColumnScope.() -> Unit,
) {
    val pack = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val resolvedLook = LocalLinkpointLook.current
    val currentOnDismiss by rememberUpdatedState(onDismissRequest)
    val currentCanDismiss by rememberUpdatedState(canDismiss)
    val currentOnDismissBlocked by rememberUpdatedState(onDismissBlocked)
    val transitionAudio = rememberModalTransitionAudioController(
        playTransitionSound = playTransitionSound,
        canDismiss = canDismiss,
    )
    val handleDismissRequest: () -> Unit = {
        if (currentCanDismiss) {
            transitionAudio.emitCloseOnce()
            currentOnDismiss()
        } else {
            currentOnDismissBlocked?.invoke()
        }
    }
    val handleClose: (() -> Unit)? = onClose?.let { closeAction ->
        {
            if (currentCanDismiss) {
                transitionAudio.emitCloseOnce()
                closeAction()
            } else {
                currentOnDismissBlocked?.invoke()
            }
        }
    }
    val glassEnabled = LocalGlassEffectsEnabled.current
    val tokens = modalChromeTokens(
        pack = pack,
        accentColor = accentColor,
        colorScheme = cs,
        typography = MaterialTheme.typography,
        extra = lp,
        resolvedLook = resolvedLook,
        glassEnabled = glassEnabled,
    )
    val density = LocalDensity.current
    val containerSize = LocalWindowInfo.current.containerSize
    val windowWidthDp = with(density) { containerSize.width.toDp() }
    val windowHeightDp = with(density) { containerSize.height.toDp() }
    val safePane = rememberHingeSafeModalPaneMetrics()
    val adaptiveSpec = resolveAdaptiveSheetSpec(
        windowWidthDp = windowWidthDp,
        archetype = archetype,
        windowHeightDp = windowHeightDp,
        safePaneWidthDp = if (safePane.isConstrained) safePane.paneWidthDp else Dp.Unspecified,
        safePaneHeightDp = if (safePane.isConstrained) safePane.paneHeightDp else Dp.Unspecified,
        lookMeasure = resolvedLook.measure,
    )
    val adaptiveSheetShape = adaptiveSheetShapeFor(
        pack = pack,
        presentation = adaptiveSpec.presentation,
        dialogShape = tokens.dialogShape,
    )

    val softKeyRegistry = app.linkpoint.viewer.ui.LocalSoftKeyRegistry.current
    val sheetCloseSoftKeyLabel = viewerStringResource("shell_soft_key_close", "Close")

    val currentHandleDismissRequest by rememberUpdatedState(handleDismissRequest)
    val currentHandleClose by rememberUpdatedState(handleClose)
    val currentTitle by rememberUpdatedState(title)
    val currentTitleTestTag by rememberUpdatedState(titleTestTag)
    val currentSubtitle by rememberUpdatedState(subtitle)
    val currentSubtitleTestTag by rememberUpdatedState(subtitleTestTag)
    val currentAccentColor by rememberUpdatedState(accentColor)
    val currentCloseTestTag by rememberUpdatedState(closeTestTag)
    val currentCloseContentDescription by rememberUpdatedState(closeContentDescription)
    val currentLeadingHeaderContent by rememberUpdatedState(leadingHeaderContent)
    val currentHeaderActions by rememberUpdatedState(headerActions)
    val currentEnableReaderTypographyToggle by rememberUpdatedState(enableReaderTypographyToggle)
    val currentScrollableBody by rememberUpdatedState(scrollableBody)
    val currentCompactHeightScrollAdaptive by rememberUpdatedState(compactHeightScrollAdaptive)
    val currentCompactMinBodyHeight by rememberUpdatedState(compactMinBodyHeight)
    val currentCompactBodyHeaderReserve by rememberUpdatedState(compactBodyHeaderReserve)
    val currentPaneTitleText by rememberUpdatedState(paneTitleText)
    val currentPlayHeaderCloseSound by rememberUpdatedState(playHeaderCloseSound)
    val currentDelegateHeaderFocus by rememberUpdatedState(delegateHeaderFocus)
    val currentHeaderFocusRequester by rememberUpdatedState(headerFocusRequester)
    val currentRestoreFocusRequester by rememberUpdatedState(restoreFocusRequester)
    val currentFocusKey by rememberUpdatedState(focusKey)
    val currentFooter by rememberUpdatedState(footer)
    val currentContent by rememberUpdatedState(content)
    val currentAdaptiveSpec by rememberUpdatedState(adaptiveSpec)
    val currentAdaptiveSheetShape by rememberUpdatedState(adaptiveSheetShape)
    val currentTransitionAudio by rememberUpdatedState(transitionAudio)
    val currentSoftKeyRegistry by rememberUpdatedState(softKeyRegistry)
    val currentSheetCloseSoftKeyLabel by rememberUpdatedState(sheetCloseSoftKeyLabel)
    val currentResolvedLook by rememberUpdatedState(resolvedLook)
    val currentTokens by rememberUpdatedState(tokens)
    val currentHostImeVisible by rememberUpdatedState(rememberEffectiveImeVisible())

    val wantModalBottomSheet =
        adaptiveSpec.presentation == AdaptiveSheetPresentation.BOTTOM_SHEET && !safePane.isConstrained
    var slotInModalBottomSheet by remember { mutableStateOf(wantModalBottomSheet) }
    var mountModalBottomSheet by remember { mutableStateOf(wantModalBottomSheet) }
    var mountDialogHost by remember { mutableStateOf(!wantModalBottomSheet) }

    LaunchedEffect(wantModalBottomSheet, slotInModalBottomSheet) {
        if (wantModalBottomSheet) {
            if (!mountModalBottomSheet) mountModalBottomSheet = true
            if (slotInModalBottomSheet && mountDialogHost) mountDialogHost = false
        } else {
            if (!mountDialogHost) mountDialogHost = true
            if (!slotInModalBottomSheet && mountModalBottomSheet) mountModalBottomSheet = false
        }
    }

    val splitWorldPaneBounds = LocalSplitCockpitWorldPaneBounds.current
    val splitPlacement = resolveWorldHudDrawerSplitPlacement(
        archetype = archetype,
        presentation = adaptiveSpec.presentation,
        drawerMaxWidthDp = adaptiveSpec.maxWidth,
        splitWorldPaneBounds = splitWorldPaneBounds,
        density = density,
        isHingeConstrained = safePane.isConstrained,
    )
    val anchorToLeadingWorldPane = !slotInModalBottomSheet &&
        adaptiveSpec.presentation == AdaptiveSheetPresentation.TRAILING_SIDE_SHEET &&
        splitPlacement.mode == WorldHudDrawerSplitAnchorMode.LEADING_WORLD_PANE_UNSCRIMMED &&
        !safePane.isConstrained && splitWorldPaneBounds.hasValidBounds

    val sheetTransitionKey = Triple(slotInModalBottomSheet, adaptiveSpec.presentation, anchorToLeadingWorldPane)
    val hostTransitionInFlight = slotInModalBottomSheet != wantModalBottomSheet || mountModalBottomSheet != wantModalBottomSheet || mountDialogHost == wantModalBottomSheet
    val bodyFocusController = rememberMovableFocusController(sheetTransitionKey)
    bodyFocusController?.onDeferRestore(hostTransitionInFlight)
    val currentBodyFocusController by rememberUpdatedState(bodyFocusController)
    val currentHostTransitionInFlight by rememberUpdatedState(hostTransitionInFlight)
    val currentHostInputModeManager by rememberUpdatedState(LocalInputModeManager.current)
    val movableSheetSurfaceContent = rememberMovableSlot<SheetSurfaceSlotParams>(
        transitionKey = sheetTransitionKey,
        deferRestore = hostTransitionInFlight,
    ) { params, focusModifier ->
        app.linkpoint.viewer.ui.RegisterSoftKeys(
            right = if (currentCanDismiss) {
                app.linkpoint.viewer.ui.SoftKeyAction(
                    label = currentSheetCloseSoftKeyLabel,
                    sound = null, // ui-audio-primitive: currentHandleDismissRequest emits sheet close transition audio
                    allowDuringTextInput = true,
                    onInvoke = currentHandleDismissRequest,
                )
            } else {
                null
            },
            priority = app.linkpoint.viewer.ui.SoftKeyPriority.MODAL,
        )
        val modalSheetTonalTier = resolveTonalSurfaceTier(
            containerColor = tokens.opaqueSurfaceRef,
            colorScheme = cs,
            fallback = LocalTonalContainerTier.current,
        )
        ProvideModalBackPressedDispatcherOwner { sheetBackDispatcher ->
            CompositionLocalProvider(
                LocalAdaptiveSheetSpec provides currentAdaptiveSpec,
                app.linkpoint.viewer.ui.LocalHostImeVisible provides currentHostImeVisible,
                LocalInsideModalWindow provides true,
                LocalEmbeddedInFloater provides false,
                LocalEmbeddedInPanelSpine provides false,
                LocalPanelSpineHeaderHeightReporter provides null,
                LocalTonalContainerTier provides modalSheetTonalTier,
            ) {
                ProvideStandaloneModalSurfaceScope {
                    var panelHasFocus by remember { mutableStateOf(false) }
                    NonModalPanelFocusEffect(
                        panelFocusRequester = currentHeaderFocusRequester,
                        restoreFocusRequester = currentRestoreFocusRequester,
                        focusKey = currentFocusKey,
                        panelHasFocus = { panelHasFocus },
                        restoreInputModeManager = currentHostInputModeManager,
                    )
                    val dpadCaptureCoordinator = LocalDpadCaptureCoordinator.current
                    val sheetView = LocalView.current
                    val imeVisible = rememberEffectiveImeVisible()
                    ThemedDockedSheetSurface(
                        modifier = focusModifier
                            .then(params.surfaceModifier)
                            .applyBottomSheetMotion(
                                rememberBottomSheetMotionState(currentAdaptiveSpec.presentation == AdaptiveSheetPresentation.TRAILING_SIDE_SHEET),
                            )
                            .onFocusChanged { panelHasFocus = it.hasFocus }
                            // ui-audio-primitive: modal sheet primitive dispatches transition close audio via currentHandleDismissRequest
                            .onPreviewKeyEvent { keyEvent ->
                                dispatchModalPreviewKeyEvent(
                                    keyEvent = keyEvent,
                                    softKeyRegistry = currentSoftKeyRegistry,
                                    focusedView = sheetView,
                                    isImeVisible = imeVisible,
                                    dpadCaptureCoordinator = dpadCaptureCoordinator,
                                    backDispatcher = sheetBackDispatcher,
                                    canDismissOnBack = currentCanDismiss || currentOnDismissBlocked != null,
                                    shouldDismissOnEscape = { key, type ->
                                        shouldDismissOverlayOnKeyEvent(
                                            key,
                                            type,
                                            currentCanDismiss || currentOnDismissBlocked != null,
                                        )
                                    },
                                    onDismiss = currentHandleDismissRequest,
                                )
                            },
                        contentModifier = if (currentTitle == null && !currentDelegateHeaderFocus) {
                            Modifier
                                .focusRequester(currentHeaderFocusRequester)
                                .linkpointFocusable()
                        } else {
                            Modifier
                        },
                        accentColor = currentAccentColor,
                        paneTitleText = if (params.applyPaneTitle) currentPaneTitleText else null,
                        showDragHandle = params.displayDragHandle,
                        applyNavigationBarsPadding = true,
                        applyImePadding = params.applySurfaceImePadding,
                        shape = currentAdaptiveSheetShape,
                        insetsModifier = params.surfaceInsetsModifier,
                    ) {
                        ProvideModalTransitionAudioScope(currentTransitionAudio) {
                            val bodyFocusModifier = Modifier.movableFocusPreserving(currentBodyFocusController, currentHostTransitionInFlight)
                            val applyReadingMeasure = currentAdaptiveSpec.applyReadingMeasure
                            val activeTitle = currentTitle
                            if (activeTitle != null) {
                                ThemedToolPanel(
                                    title = activeTitle,
                                    titleTestTag = currentTitleTestTag,
                                    subtitle = currentSubtitle,
                                    subtitleTestTag = currentSubtitleTestTag,
                                    accentColor = currentAccentColor,
                                    onClose = currentHandleClose,
                                    closeEnabled = currentCanDismiss || currentOnDismissBlocked != null,
                                    playCloseSound = currentPlayHeaderCloseSound,
                                    closeTestTag = currentCloseTestTag,
                                    closeContentDescription = currentCloseContentDescription,
                                    leadingHeaderContent = currentLeadingHeaderContent,
                                    headerActions = currentHeaderActions,
                                    enableReaderTypographyToggle = currentEnableReaderTypographyToggle,
                                    headerFocusRequester = currentHeaderFocusRequester,
                                    scrollableBody = currentScrollableBody,
                                    compactHeightScrollAdaptive = currentCompactHeightScrollAdaptive,
                                    compactMinBodyHeight = currentCompactMinBodyHeight,
                                    compactBodyHeaderReserve = currentCompactBodyHeaderReserve,
                                    embeddedInSheet = true,
                                    bodyFocusModifier = bodyFocusModifier,
                                    applyReadingMeasure = applyReadingMeasure,
                                    modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                                    footer = currentFooter,
                                    content = currentContent,
                                )
                            } else {
                                val panelStyle = panelChromeStyle(
                                    pack = LocalLinkpointLayout.current,
                                    accentColor = currentAccentColor,
                                    colorScheme = MaterialTheme.colorScheme,
                                    typography = MaterialTheme.typography,
                                    extra = LocalLinkpoint.current,
                                    resolvedLook = currentResolvedLook,
                                    glassEnabled = LocalGlassEffectsEnabled.current,
                                )
                                PanelSpineContainer(
                                    spine = panelStyle.spine,
                                    accentColor = currentAccentColor,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f, fill = false),
                                ) { spineContentModifier ->
                                    CompositionLocalProvider(LocalPanelHeaderFocusRequester provides currentHeaderFocusRequester) {
                                        val maxMeasure = if (applyReadingMeasure) {
                                            currentResolvedLook.measure
                                        } else {
                                            null
                                        }
                                        val bodyScrollState = rememberScrollState()
                                        val activeFooter = currentFooter
                                        var measuredFooterHeightPx by remember { mutableIntStateOf(0) }
                                        val footerChrome: (@Composable () -> Unit)? = activeFooter?.let { footerContent ->
                                            {
                                                val densityTokens = currentResolvedLook.densityTokens
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .onSizeChanged { measuredFooterHeightPx = it.height },
                                                ) {
                                                    UntitledBottomSheetFooterDivider(
                                                        dividerKind = currentResolvedLook.dialogFooterChrome.dividerKind,
                                                        chromeProfile = currentResolvedLook.chromeProfile,
                                                        navChrome = LocalLinkpointLayout.current.navChrome,
                                                        accentColor = currentAccentColor,
                                                        opaqueSurfaceRef = currentTokens.opaqueSurfaceRef,
                                                        highContrast = currentResolvedLook.highContrast,
                                                    )
                                                    Box(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        contentAlignment = Alignment.TopCenter,
                                                    ) {
                                                        Column(
                                                            modifier = Modifier
                                                                .then(
                                                                    if (maxMeasure != null) {
                                                                        Modifier.widthIn(max = maxMeasure)
                                                                    } else {
                                                                        Modifier
                                                                    },
                                                                )
                                                                .fillMaxWidth()
                                                                .padding(
                                                                    horizontal = densityTokens.screenPadding,
                                                                    vertical = densityTokens.itemSpacing,
                                                                ),
                                                            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                                                        ) {
                                                            CompositionLocalProvider(LocalPanelHeaderFocusRequester provides null) {
                                                                footerContent()
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                        BoxWithConstraints(
                                            modifier = spineContentModifier.fillMaxWidth(),
                                            contentAlignment = Alignment.TopCenter,
                                        ) {
                                            val hasBoundedHeight = constraints.hasBoundedHeight
                                            val effectiveMinBodyHeight = resolveEffectiveCompactMinBodyHeight(
                                                compactMinBodyHeight = currentCompactMinBodyHeight,
                                                compactBodyHeaderReserve = currentCompactBodyHeaderReserve,
                                                fontScale = currentEffectiveFontScale(),
                                            )
                                            val minBodyHeightPx = with(LocalDensity.current) { effectiveMinBodyHeight.roundToPx() }
                                            val effectiveFooterHeightPx = if (footerChrome != null) measuredFooterHeightPx else 0
                                            val rawUseCompactUnifiedScroll = currentCompactHeightScrollAdaptive &&
                                                hasBoundedHeight &&
                                                (constraints.maxHeight - effectiveFooterHeightPx) < minBodyHeightPx
                                            val useCompactUnifiedScroll = rememberLatchedCompactScroll(
                                                rawEnabled = rawUseCompactUnifiedScroll,
                                                canLatch = currentCompactHeightScrollAdaptive && hasBoundedHeight,
                                            )
                                            val inheritedUnifiedScroll = LocalCompactChromeUnifiedScroll.current
                                            CompositionLocalProvider(
                                                LocalCompactChromeUnifiedScroll provides (inheritedUnifiedScroll || useCompactUnifiedScroll),
                                            ) {
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .then(
                                                            // verticalScroll crashes under infinite max height
                                                            // (unbounded dialog/bottom-sheet hosts in compact
                                                            // landscape, tabletop and flip configs); only
                                                            // scroll when the host bounds our height.
                                                            if (hasBoundedHeight && useCompactUnifiedScroll) {
                                                                Modifier.verticalScroll(bodyScrollState)
                                                            } else {
                                                                Modifier
                                                            },
                                                        ),
                                                    horizontalAlignment = Alignment.CenterHorizontally,
                                                ) {
                                                    Column(
                                                        modifier = Modifier
                                                            .then(
                                                                if (maxMeasure != null) {
                                                                    Modifier.widthIn(max = maxMeasure)
                                                                } else {
                                                                    Modifier
                                                                },
                                                            )
                                                            .fillMaxWidth()
                                                            .then(
                                                                if (!useCompactUnifiedScroll && footerChrome != null) {
                                                                    Modifier.weight(1f, fill = false)
                                                                } else {
                                                                    Modifier
                                                                },
                                                            )
                                                            .then(
                                                                if (hasBoundedHeight && !useCompactUnifiedScroll && currentScrollableBody) {
                                                                    Modifier.verticalScroll(bodyScrollState)
                                                                } else {
                                                                    Modifier
                                                                },
                                                            )
                                                            .then(bodyFocusModifier),
                                                        content = currentContent,
                                                    )
                                                    footerChrome?.invoke()
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        ModalSoftKeyBar(applySystemBarPadding = false)
                    }
                }
            }
        }
    }

    if (mountModalBottomSheet) {
        RegisterBackdropBlurOverlay()
        val dpadCaptureCoordinator = remember { DpadCaptureCoordinator() }
        val coroutineScope = rememberCoroutineScope()
        val blockedByConfirmGuard = remember { booleanArrayOf(false) }
        val effectiveSheetState = sheetState ?: rememberModalBottomSheetState(
            skipPartiallyExpanded = true,
            confirmValueChange = { targetValue ->
                if (targetValue == SheetValue.Hidden && slotInModalBottomSheet && !currentCanDismiss) {
                    if (!blockedByConfirmGuard[0]) {
                        blockedByConfirmGuard[0] = true
                        currentOnDismissBlocked?.invoke()
                        val _ = coroutineScope.launch {
                            delay(300L)
                            blockedByConfirmGuard[0] = false
                        }
                    }
                    false
                } else {
                    true
                }
            },
        )
        var hasBeenVisible by remember(effectiveSheetState) {
            mutableStateOf(effectiveSheetState.isVisible)
        }
        LaunchedEffect(effectiveSheetState, canDismiss) {
            snapshotFlow { effectiveSheetState.currentValue to effectiveSheetState.targetValue }
                .collect { (currentValue, targetValue) ->
                    if (currentValue != SheetValue.Hidden) {
                        hasBeenVisible = true
                    } else if (slotInModalBottomSheet && hasBeenVisible && !currentCanDismiss && targetValue == SheetValue.Hidden) {
                        effectiveSheetState.show()
                    }
                }
        }
        // ui-audio-primitive: ThemedBottomSheet wraps Material3 ModalBottomSheet with sheet open/close audio
        ModalBottomSheet(
            onDismissRequest = sheetHostDismissAction(true, { slotInModalBottomSheet }) dismiss@{
                if (dpadCaptureCoordinator.tryExitActiveCapture()) {
                    val _ = coroutineScope.launch {
                        effectiveSheetState.show()
                    }
                    return@dismiss
                }
                val alreadyReportedBlocked = !currentCanDismiss && blockedByConfirmGuard[0]
                blockedByConfirmGuard[0] = false
                if (!alreadyReportedBlocked) {
                    handleDismissRequest()
                }
                if (
                    !currentCanDismiss &&
                    (
                        effectiveSheetState.currentValue == SheetValue.Hidden ||
                            effectiveSheetState.targetValue == SheetValue.Hidden
                        )
                ) {
                    val _ = coroutineScope.launch {
                        effectiveSheetState.show()
                    }
                }
            },
            sheetState = effectiveSheetState,
            sheetMaxWidth = if (adaptiveSpec.maxWidth != Dp.Unspecified) {
                adaptiveSpec.maxWidth
            } else {
                BottomSheetDefaults.SheetMaxWidth
            },
            shape = RectangleShape,
            containerColor = Color.Transparent,
            contentColor = tokens.contentColor,
            dragHandle = null,
            contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
            properties = ModalBottomSheetProperties(
                shouldDismissOnBackPress = slotInModalBottomSheet && (canDismiss || onDismissBlocked != null),
            ),
            modifier = modifier,
        ) {
            SyncDialogWindowSystemBars()
            LaunchedEffect(wantModalBottomSheet) {
                if (wantModalBottomSheet && !slotInModalBottomSheet) {
                    slotInModalBottomSheet = true
                }
            }
            if (slotInModalBottomSheet) {
                val topSafeInsetDp = with(density) { safeAreaChromeInsets().getTop(density).toDp() }
                val bottomSheetHeightBound = if (windowHeightDp > 0.dp) {
                    Modifier.heightIn(max = (windowHeightDp - topSafeInsetDp).coerceAtLeast(0.dp))
                } else {
                    Modifier
                }
                CompositionLocalProvider(LocalDpadCaptureCoordinator provides dpadCaptureCoordinator) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .safeAreaChromePadding(WindowInsetsSides.Top),
                    ) {
                        movableSheetSurfaceContent(
                            SheetSurfaceSlotParams(
                                surfaceModifier = bottomSheetHeightBound.testTag("adaptive_bottom_sheet"),
                                displayDragHandle = showDragHandle,
                                surfaceInsetsModifier = null,
                                applySurfaceImePadding = true,
                                applyPaneTitle = true,
                            ),
                        )
                    }
                }
            }
        }
    }

    if (mountDialogHost) {
        val presentation = adaptiveSpec.presentation
        val dialogScrimColor = rememberAnimatedSheetScrimColor(
            presentation = presentation,
            archetype = archetype,
            scrimBaseColor = cs.scrim,
            forceScrimFallback = splitPlacement.useScrimFallback,
        )
        val paneContentAlignment = when (presentation) {
            AdaptiveSheetPresentation.BOTTOM_SHEET -> Alignment.BottomCenter
            AdaptiveSheetPresentation.TRAILING_SIDE_SHEET -> Alignment.CenterEnd
            AdaptiveSheetPresentation.CENTERED_MODAL -> Alignment.Center
        }
        val resolvedScrimTestTag = scrimTestTag ?: when (presentation) {
            AdaptiveSheetPresentation.BOTTOM_SHEET -> "adaptive_bottom_sheet_scrim"
            AdaptiveSheetPresentation.TRAILING_SIDE_SHEET -> "adaptive_trailing_side_sheet_scrim"
            AdaptiveSheetPresentation.CENTERED_MODAL -> "adaptive_centered_modal_scrim"
        }
        val resolvedPaneTestTag = when (presentation) {
            AdaptiveSheetPresentation.BOTTOM_SHEET -> "hinge_safe_bottom_sheet_pane"
            AdaptiveSheetPresentation.TRAILING_SIDE_SHEET -> "hinge_safe_trailing_side_sheet_pane"
            AdaptiveSheetPresentation.CENTERED_MODAL -> "hinge_safe_centered_modal_pane"
        }
        val dismissDialogHost = sheetHostDismissAction(
            modalHost = false,
            ownsModalSlot = { slotInModalBottomSheet },
            action = handleDismissRequest,
        )
        ThemedModalDialog(
            onDismissRequest = dismissDialogHost,
            paneTitle = paneTitleText.orEmpty(),
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
                dismissOnBackPress = !slotInModalBottomSheet && (canDismiss || onDismissBlocked != null),
                dismissOnClickOutside = !slotInModalBottomSheet && (canDismiss || onDismissBlocked != null),
            ),
            playTransitionSound = false,
            canDismiss = canDismiss,
            onDismissBlocked = onDismissBlocked?.let { action ->
                sheetHostDismissAction(false, { slotInModalBottomSheet }, action)
            },
            hingeSafe = false,
            dimBehind = false,
            blurBackdrop = dialogScrimColor != Color.Transparent,
            registerSoftKeys = false,
            showSoftKeyBar = false,
        ) { _ ->
            LaunchedEffect(wantModalBottomSheet) {
                if (!wantModalBottomSheet && slotInModalBottomSheet) {
                    slotInModalBottomSheet = false
                }
            }
            HingeSafeModalFrame(
                paneContentAlignment = paneContentAlignment,
                fillWindowWhenUnconstrained = true,
                scrimColor = dialogScrimColor,
                scrimTestTag = resolvedScrimTestTag,
                onScrimClick = {
                    if (currentCanDismiss || currentOnDismissBlocked != null) {
                        dismissDialogHost()
                    }
                },
                paneTestTag = resolvedPaneTestTag,
            ) { activePane ->
                if (!slotInModalBottomSheet) {
                    val outerBoxModifier = if (presentation == AdaptiveSheetPresentation.CENTERED_MODAL) {
                        Modifier
                            .fillMaxSize()
                            .safeAreaChromePadding()
                            .imePadding()
                            .padding(LocalLinkpointDensity.current.controlHorizontalPadding)
                    } else {
                        Modifier
                    }
                    val innerBoxModifier = when (presentation) {
                        AdaptiveSheetPresentation.BOTTOM_SHEET -> {
                            val topSafeInsetPx = safeAreaChromeInsets().getTop(density)
                            val remainingTopClearanceDp = with(density) {
                                (topSafeInsetPx - activePane.safePanePx.topPx).coerceAtLeast(0f).toDp()
                            }
                            val foldableMaxHeightDp =
                                (activePane.paneHeightDp - remainingTopClearanceDp).coerceAtLeast(0.dp)
                            val sheetMaxWidth = if (adaptiveSpec.maxWidth != Dp.Unspecified) {
                                adaptiveSpec.maxWidth.coerceAtMost(activePane.paneWidthDp)
                            } else {
                                activePane.paneWidthDp
                            }
                            modifier
                                .widthIn(max = sheetMaxWidth)
                                .fillMaxWidth()
                                .heightIn(max = foldableMaxHeightDp)
                        }

                        AdaptiveSheetPresentation.TRAILING_SIDE_SHEET -> {
                            val sheetMaxWidth = if (activePane.isConstrained && activePane.paneWidthDp > 0.dp) {
                                adaptiveSpec.maxWidth.coerceAtMost(activePane.paneWidthDp)
                            } else {
                                adaptiveSpec.maxWidth
                            }
                            modifier
                                .widthIn(max = sheetMaxWidth)
                                .fillMaxWidth()
                                .fillMaxHeight()
                        }

                        AdaptiveSheetPresentation.CENTERED_MODAL -> {
                            val effectiveHeightDp = if (activePane.isConstrained && activePane.paneHeightDp > 0.dp) {
                                activePane.paneHeightDp
                            } else {
                                windowHeightDp
                            }
                            val centeredMaxHeight = centeredModalMaxHeightFor(effectiveHeightDp, archetype, windowWidthDp)
                            val sheetMaxWidth = if (activePane.isConstrained && activePane.paneWidthDp > 0.dp) {
                                adaptiveSpec.maxWidth.coerceAtMost(activePane.paneWidthDp)
                            } else {
                                adaptiveSpec.maxWidth
                            }
                            modifier
                                .widthIn(max = sheetMaxWidth)
                                .fillMaxWidth()
                                .heightIn(max = centeredMaxHeight)
                        }
                    }
                    val slotParams = when (presentation) {
                        AdaptiveSheetPresentation.BOTTOM_SHEET -> SheetSurfaceSlotParams(
                            surfaceModifier = Modifier
                                .fillMaxWidth()
                                .testTag("adaptive_bottom_sheet"),
                            displayDragHandle = showDragHandle,
                            surfaceInsetsModifier = null,
                            applySurfaceImePadding = true,
                            applyPaneTitle = false,
                        )

                        AdaptiveSheetPresentation.TRAILING_SIDE_SHEET -> SheetSurfaceSlotParams(
                            surfaceModifier = Modifier
                                .fillMaxSize()
                                .testTag("adaptive_trailing_side_sheet"),
                            displayDragHandle = false,
                            surfaceInsetsModifier = Modifier.safeAreaChromePadding(
                                if (
                                    splitPlacement.mode == WorldHudDrawerSplitAnchorMode.LEADING_WORLD_PANE_UNSCRIMMED &&
                                    !activePane.isConstrained
                                ) {
                                    WindowInsetsSides.Vertical
                                } else {
                                    WindowInsetsSides.End + WindowInsetsSides.Vertical
                                },
                            ),
                            applySurfaceImePadding = true,
                            applyPaneTitle = false,
                        )

                        AdaptiveSheetPresentation.CENTERED_MODAL -> SheetSurfaceSlotParams(
                            surfaceModifier = Modifier
                                .fillMaxWidth()
                                .testTag("adaptive_centered_modal"),
                            displayDragHandle = false,
                            surfaceInsetsModifier = Modifier,
                            applySurfaceImePadding = false,
                            applyPaneTitle = false,
                        )
                    }

                    val effectiveAnchorToLeadingWorldPane =
                        anchorToLeadingWorldPane && !activePane.isConstrained

                    if (effectiveAnchorToLeadingWorldPane) {
                        var anchorHostOriginInWindow by remember { mutableStateOf(Offset.Zero) }
                        Layout(
                            content = {
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.CenterEnd,
                                ) {
                                    Box(
                                        modifier = innerBoxModifier.pointerInput(Unit) {
                                            // ui-audio-quiet: consumes interior sheet taps so backdrop scrim does not dismiss
                                            detectTapGestures {}
                                        },
                                    ) {
                                        movableSheetSurfaceContent(slotParams)
                                    }
                                }
                            },
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("world_hud_drawer_split_anchor_pane")
                                .onGloballyPositioned { coords ->
                                    val origin = coords.positionInWindow()
                                    if (origin != anchorHostOriginInWindow) {
                                        anchorHostOriginInWindow = origin
                                    }
                                },
                        ) { measurables, constraints ->
                            val paneLeft = (splitWorldPaneBounds.leftPx - anchorHostOriginInWindow.x).roundToInt().coerceIn(0, constraints.maxWidth)
                            val paneTop = (splitWorldPaneBounds.topPx - anchorHostOriginInWindow.y).roundToInt().coerceIn(0, constraints.maxHeight)
                            val paneWidth = splitWorldPaneBounds.widthPx.roundToInt().coerceIn(0, (constraints.maxWidth - paneLeft).coerceAtLeast(0))
                            val paneHeight = splitWorldPaneBounds.heightPx.roundToInt().coerceIn(0, (constraints.maxHeight - paneTop).coerceAtLeast(0))
                            val placeable = measurables.first().measure(Constraints.fixed(width = paneWidth, height = paneHeight))
                            layout(constraints.maxWidth, constraints.maxHeight) {
                                placeable.place(x = paneLeft, y = paneTop)
                            }
                        }
                    } else {
                        Box(
                            modifier = outerBoxModifier,
                            contentAlignment = paneContentAlignment,
                        ) {
                            Box(
                                modifier = innerBoxModifier.pointerInput(Unit) {
                                    // ui-audio-quiet: consumes interior sheet taps so backdrop scrim does not dismiss
                                    detectTapGestures {}
                                },
                            ) {
                                movableSheetSurfaceContent(slotParams)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UntitledBottomSheetFooterDivider(
    dividerKind: app.linkpoint.viewer.theme.DialogFooterDividerKind,
    chromeProfile: app.linkpoint.viewer.theme.ChromeProfile,
    navChrome: app.linkpoint.viewer.theme.NavChrome,
    accentColor: Color,
    opaqueSurfaceRef: Color,
    highContrast: Boolean,
) {
    when (
        val footerDivider = resolveUntitledBottomSheetFooterDivider(
            dividerKind = dividerKind,
            chromeProfile = chromeProfile,
            navChrome = navChrome,
        )
    ) {
        ToolChromeFooterDivider.None -> Unit

        ToolChromeFooterDivider.ArtDecoRule -> ArtDecoRuleHeaderDivider(
            modifier = Modifier.testTag("bottom_sheet_footer_divider"),
            metallic = LocalLinkpoint.current.metallic,
            fallbackAccent = accentColor,
            showSteppedTicks = true,
            surfaceBackground = opaqueSurfaceRef,
        )

        ToolChromeFooterDivider.StargateRule -> StargateTacticalFooterRule(
            modifier = Modifier.testTag("bottom_sheet_footer_divider"),
            accentColor = accentColor,
            surfaceBackground = opaqueSurfaceRef,
            highContrast = highContrast,
        )

        is ToolChromeFooterDivider.Horizontal -> ThemedHorizontalDivider(
            modifier = Modifier.testTag("bottom_sheet_footer_divider"),
            style = footerDivider.style,
        )
    }
}
