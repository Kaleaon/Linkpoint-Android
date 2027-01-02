package app.linkpoint.viewer.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.layout.LayoutPackStateController
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.FloaterActionButtonStyle
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.ResolvedFloaterChrome
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.buildFloaterMoveCustomActions
import app.linkpoint.viewer.ui.components.buildFloaterResizeCustomActions
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.requestFocusSafely
import kotlinx.coroutines.CancellationException
import kotlin.math.ceil
import kotlin.math.roundToInt
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

internal data class FloaterWindowA11yLabels(
    val titlebarCd: String,
    val geometryCd: String,
    val moreActionsCd: String,
    val geometryStateDescription: String,
    val overflowStateDescription: String,
    val shadeCd: String,
    val shadeStateDescription: String,
    val minimiseCd: String,
    val closeCd: String,
    val resizeCd: String,
)

internal class FloaterWindowFrameState(
    val panelId: String,
    val focusRequester: FocusRequester,
    val geometryTriggerFocusRequester: FocusRequester,
    val overflowTriggerFocusRequester: FocusRequester,
    val focusInteractionSource: MutableInteractionSource,
    val titlebarInteractionSource: MutableInteractionSource,
    val initialClampedRect: LpRect,
    private val currentRectState: State<LpRect>,
    private val currentViewportState: State<LpViewport>,
    private val currentShadedState: State<Boolean>,
    private val currentShadedHeaderHeightDpState: State<Int>,
    private val currentOnFocusState: State<() -> Unit>,
    private val currentOnRectChangeState: State<(LpRect) -> Unit>,
    private val currentOnResetRectState: State<(() -> Unit)?>,
    private val currentOnTransientRectChangeState: State<((LpRect) -> Unit)?>,
    private val currentOnRectCommitState: State<(() -> Unit)?>,
    private val currentOnToggleShadeState: State<() -> Unit>,
    private val currentOnMinimiseState: State<() -> Unit>,
    private val currentOnCloseState: State<() -> Unit>,
    private val currentOnComposeFocusChangedState: State<((Boolean) -> Unit)?>,
    private val currentPerformUiAudioState: State<(UiInteractionSound) -> Unit>,
    private val currentFocusRequesterState: State<FocusRequester>,
) {
    var hasComposeFocus by mutableStateOf(false)
    var geometryPopoverOpen by mutableStateOf(false)
    var shouldRestoreGeometryTriggerFocus by mutableStateOf(false)
    var overflowMenuOpen by mutableStateOf(false)
    var shouldRestoreOverflowTriggerFocus by mutableStateOf(false)
    var lastReportedFocus by mutableStateOf(false)
    var wasFocusedBeforeShade by mutableStateOf(false)
    var focusedByPointer by mutableStateOf(false)
    var activeResizeEdge by mutableStateOf<FloaterResizeEdge?>(null)
    var isMoving by mutableStateOf(false)
    var lastTitlebarTapUptimeMs by mutableLongStateOf(0L)
    var measuredElbowBadgeWidthDp by mutableStateOf<Dp?>(null)
    var measuredExtraActionWidthDp by mutableStateOf<Dp?>(null)
    var measuredWrappedExtraActionRowHeightDp by mutableStateOf<Dp?>(null)

    val hasEffectiveFocus: Boolean
        get() = hasComposeFocus || overflowMenuOpen || geometryPopoverOpen

    val isResizing: Boolean
        get() = activeResizeEdge != null

    val isDraggingWindow: Boolean
        get() = isMoving || isResizing

    val currentRect: LpRect get() = currentRectState.value
    val currentViewport: LpViewport get() = currentViewportState.value
    val currentShaded: Boolean get() = currentShadedState.value
    val currentShadedHeaderHeightDp: Int get() = currentShadedHeaderHeightDpState.value
    val currentOnFocus: () -> Unit get() = currentOnFocusState.value
    val currentOnRectChange: (LpRect) -> Unit get() = currentOnRectChangeState.value
    val currentOnTransientRectChange: ((LpRect) -> Unit)? get() = currentOnTransientRectChangeState.value
    val currentOnRectCommit: (() -> Unit)? get() = currentOnRectCommitState.value
    val currentOnToggleShade: () -> Unit get() = currentOnToggleShadeState.value
    val currentOnMinimise: () -> Unit get() = currentOnMinimiseState.value
    val currentOnClose: () -> Unit get() = currentOnCloseState.value
    val currentOnComposeFocusChanged: ((Boolean) -> Unit)? get() = currentOnComposeFocusChangedState.value
    val currentPerformUiAudio: (UiInteractionSound) -> Unit get() = currentPerformUiAudioState.value

    fun onResetGeometry() {
        val resetHandler = currentOnResetRectState.value
        if (resetHandler != null) {
            resetHandler()
        } else {
            currentOnRectChange(
                LayoutPackStateController.enforceFloaterRect(
                    rect = initialClampedRect,
                    viewport = currentViewport,
                    shaded = currentShaded,
                    headerHeightDp = currentShadedHeaderHeightDp,
                ),
            )
        }
    }

    fun focusFromPointer() {
        currentOnFocus()
        if (!hasComposeFocus) {
            focusedByPointer = true
            val _ = runCatching { currentFocusRequesterState.value.requestFocus() }
                .onFailure { if (it is CancellationException) throw it }
        }
    }

    fun onComposeFocusStateChanged(hasFocus: Boolean, isFocused: Boolean) {
        if (!isFocused) {
            focusedByPointer = false
        }
        if (hasComposeFocus != hasFocus) {
            hasComposeFocus = hasFocus
            val effectiveFocus = hasFocus || overflowMenuOpen || geometryPopoverOpen
            if (lastReportedFocus != effectiveFocus) {
                lastReportedFocus = effectiveFocus
                currentOnComposeFocusChanged?.invoke(effectiveFocus)
            }
        }
        if (hasFocus) currentOnFocus()
    }
}

internal data class FloaterWindowFrameSnapshot(
    val state: FloaterWindowFrameState,
    val chrome: ResolvedFloaterChrome,
    val isSharpBevel: Boolean,
    val sharpBevelFrameInset: Dp,
    val minTouchTarget: Dp,
    val elbowBadgeHorizontalPadding: Dp,
    val elbowBadgeLayout: FloaterElbowBadgeLayout,
    val useTrafficLightControls: Boolean,
    val displayTitle: String,
    val headerHeightDp: Dp,
    val shadedOuterHeightDp: Dp,
    val shadedHeaderHeightDp: Int,
    val clampedRect: LpRect,
    val useCompactOverflow: Boolean,
    val wrapExtraActionToSecondRow: Boolean,
    val isGeometricSteppedChrome: Boolean,
    val a11yLabels: FloaterWindowA11yLabels,
    val moveCustomActions: List<CustomAccessibilityAction>,
    val resizeCustomActions: List<CustomAccessibilityAction>,
)

@Composable
internal fun rememberFloaterWindowFrameSnapshot(
    panelId: String,
    title: String,
    rect: LpRect,
    viewport: LpViewport,
    isFocused: Boolean,
    shaded: Boolean,
    canMinimise: Boolean,
    canClose: Boolean,
    hasExtraAction: Boolean,
    hasPopOutAction: Boolean = false,
    focusRequester: FocusRequester,
    onFocus: () -> Unit,
    onRectChange: (LpRect) -> Unit,
    onResetRect: (() -> Unit)?,
    onTransientRectChange: ((LpRect) -> Unit)?,
    onRectCommit: (() -> Unit)?,
    onToggleShade: () -> Unit,
    onMinimise: () -> Unit,
    onClose: () -> Unit,
    onComposeFocusChanged: ((Boolean) -> Unit)?,
): FloaterWindowFrameSnapshot {
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val layoutDirection = LocalLayoutDirection.current

    val chrome = look.resolveFloaterChrome(isActive = isFocused, isShaded = shaded)
    val isSharpBevel = !chrome.isWinampClassicChrome && (LookResolver.isSharpBevel(layout) || chrome.isBevelFrame)
    val sharpBevelFrameInset = resolveFloaterSharpBevelFrameInset(
        look = look,
        layout = layout,
        isSharpBevel = isSharpBevel,
    )
    val minTouchTarget = look.densityTokens.minTouchTarget
    val elbowBadgeHorizontalPadding = look.lcars.headerHorizontalPadding
    val elbowBadgeLayout = rememberFloaterElbowBadgeLayout(
        chrome = chrome,
        horizontalPadding = elbowBadgeHorizontalPadding,
    )
    val useTrafficLightControls = chrome.actionButtonStyle == FloaterActionButtonStyle.TRAFFIC_LIGHT
    val displayTitle = resolveFloaterDisplayTitle(title = title, chrome = chrome)
    val headerHeightDp = maxOf(chrome.titleBarHeight, minTouchTarget)
    val shadedOuterHeightDp = resolveShadedFloaterOuterHeightDp(look = look, layout = layout)
    val singleRowShadedHeaderHeightDp = shadedOuterHeightDp.value.roundToInt().coerceAtLeast(1)
    val widthClampedRect = LayoutPackStateController.enforceFloaterRect(
        rect = rect,
        viewport = viewport,
        shaded = shaded,
        headerHeightDp = singleRowShadedHeaderHeightDp,
    )

    val currentRectState = rememberUpdatedState(rect)
    val currentViewportState = rememberUpdatedState(viewport)
    val currentShadedState = rememberUpdatedState(shaded)
    val currentShadedHeaderHeightDpState = remember(panelId) {
        mutableIntStateOf(singleRowShadedHeaderHeightDp)
    }
    val currentOnFocusState = rememberUpdatedState(onFocus)
    val currentOnRectChangeState = rememberUpdatedState(onRectChange)
    val currentOnResetRectState = rememberUpdatedState(onResetRect)
    val currentOnTransientRectChangeState = rememberUpdatedState(onTransientRectChange)
    val currentOnRectCommitState = rememberUpdatedState(onRectCommit)
    val currentOnToggleShadeState = rememberUpdatedState(onToggleShade)
    val currentOnMinimiseState = rememberUpdatedState(onMinimise)
    val currentOnCloseState = rememberUpdatedState(onClose)
    val currentOnComposeFocusChangedState = rememberUpdatedState(onComposeFocusChanged)
    val performUiAudio = rememberUiAudioPerformer()
    val currentPerformUiAudioState = rememberUpdatedState(performUiAudio)
    val currentFocusRequesterState = rememberUpdatedState(focusRequester)

    val state = remember(panelId) {
        FloaterWindowFrameState(
            panelId = panelId,
            focusRequester = focusRequester,
            geometryTriggerFocusRequester = FocusRequester(),
            overflowTriggerFocusRequester = FocusRequester(),
            focusInteractionSource = MutableInteractionSource(),
            titlebarInteractionSource = MutableInteractionSource(),
            initialClampedRect = widthClampedRect,
            currentRectState = currentRectState,
            currentViewportState = currentViewportState,
            currentShadedState = currentShadedState,
            currentShadedHeaderHeightDpState = currentShadedHeaderHeightDpState,
            currentOnFocusState = currentOnFocusState,
            currentOnRectChangeState = currentOnRectChangeState,
            currentOnResetRectState = currentOnResetRectState,
            currentOnTransientRectChangeState = currentOnTransientRectChangeState,
            currentOnRectCommitState = currentOnRectCommitState,
            currentOnToggleShadeState = currentOnToggleShadeState,
            currentOnMinimiseState = currentOnMinimiseState,
            currentOnCloseState = currentOnCloseState,
            currentOnComposeFocusChangedState = currentOnComposeFocusChangedState,
            currentPerformUiAudioState = currentPerformUiAudioState,
            currentFocusRequesterState = currentFocusRequesterState,
        )
    }

    LaunchedEffect(
        panelId,
        chrome.elbowBadge.visible,
        chrome.elbowBadge.label,
        elbowBadgeHorizontalPadding,
        elbowBadgeLayout.effectiveFontScale,
        elbowBadgeLayout.maxBadgeWidth,
    ) {
        state.measuredElbowBadgeWidthDp = null
    }
    LaunchedEffect(panelId, hasExtraAction) {
        state.measuredExtraActionWidthDp = null
        state.measuredWrappedExtraActionRowHeightDp = null
    }

    SideEffect {
        if (!shaded) {
            state.wasFocusedBeforeShade = state.hasEffectiveFocus
        }
        if (state.lastReportedFocus != state.hasEffectiveFocus) {
            state.lastReportedFocus = state.hasEffectiveFocus
            state.currentOnComposeFocusChanged?.invoke(state.hasEffectiveFocus)
        }
    }

    LaunchedEffect(shaded) {
        if (shaded && state.wasFocusedBeforeShade && !state.hasComposeFocus) {
            val _ = runCatching { focusRequester.requestFocus() }
                .onFailure { if (it is CancellationException) throw it }
        }
    }

    DisposableEffect(panelId) {
        onDispose {
            if (state.lastReportedFocus) {
                state.lastReportedFocus = false
                state.hasComposeFocus = false
                state.currentOnComposeFocusChanged?.invoke(false)
            }
        }
    }

    val extraActionReservedWidth =
        (if (hasExtraAction) state.measuredExtraActionWidthDp ?: FLOATER_EXTRA_ACTION_DEFAULT_WIDTH_DP.dp else 0.dp) +
            if (hasPopOutAction) minTouchTarget else 0.dp
    val effectiveElbowBadgeWidth = if (chrome.elbowBadge.visible) {
        state.measuredElbowBadgeWidthDp ?: elbowBadgeLayout.estimatedTotalWidth
    } else {
        null
    }
    val innerFloaterWidthDp = (widthClampedRect.widthDp.dp - sharpBevelFrameInset * 2).coerceAtLeast(0.dp)
    val useCompactOverflow = shouldCollapseFloaterCaptionActions(
        floaterWidthDp = innerFloaterWidthDp,
        chrome = chrome,
        minTouchTarget = minTouchTarget,
        elbowBadgeHorizontalPadding = elbowBadgeHorizontalPadding,
        useTrafficLightControls = useTrafficLightControls,
        canMinimise = canMinimise,
        canClose = canClose,
        layoutDirection = layoutDirection,
        extraActionWidth = extraActionReservedWidth,
        measuredElbowBadgeWidth = effectiveElbowBadgeWidth,
    )
    val wrapExtraActionToSecondRow = hasExtraAction && shouldWrapFloaterExtraActionToSecondRow(
        floaterWidthDp = innerFloaterWidthDp,
        chrome = chrome,
        minTouchTarget = minTouchTarget,
        useTrafficLightControls = useTrafficLightControls,
        canClose = canClose,
        extraActionWidth = extraActionReservedWidth,
        measuredElbowBadgeWidth = effectiveElbowBadgeWidth,
        layoutDirection = layoutDirection,
    )
    val effectiveShadedOuterHeightDp = resolveEffectiveShadedFloaterOuterHeightDp(
        singleRowOuterHeightDp = shadedOuterHeightDp,
        wrapExtraActionToSecondRow = wrapExtraActionToSecondRow,
        measuredWrappedExtraActionRowHeightDp = state.measuredWrappedExtraActionRowHeightDp,
        minTouchTarget = minTouchTarget,
        titleBarPadding = chrome.titleBarPadding,
    )
    val shadedHeaderHeightDp = if (wrapExtraActionToSecondRow) {
        ceil(effectiveShadedOuterHeightDp.value).toInt().coerceAtLeast(1)
    } else {
        singleRowShadedHeaderHeightDp
    }
    currentShadedHeaderHeightDpState.intValue = shadedHeaderHeightDp
    val clampedRect = if (shaded && wrapExtraActionToSecondRow) {
        LayoutPackStateController.enforceFloaterRect(
            rect = rect,
            viewport = viewport,
            shaded = true,
            headerHeightDp = shadedHeaderHeightDp,
        )
    } else {
        widthClampedRect
    }

    LaunchedEffect(useCompactOverflow) {
        if (!useCompactOverflow && state.overflowMenuOpen) {
            state.overflowMenuOpen = false
        }
    }

    LaunchedEffect(state.geometryPopoverOpen, state.shouldRestoreGeometryTriggerFocus, useCompactOverflow) {
        if (!state.geometryPopoverOpen && state.shouldRestoreGeometryTriggerFocus) {
            state.shouldRestoreGeometryTriggerFocus = false
            if (useCompactOverflow) {
                val _ = state.overflowTriggerFocusRequester.requestFocusSafely()
            } else {
                val _ = state.geometryTriggerFocusRequester.requestFocusSafely()
            }
        }
    }

    LaunchedEffect(state.overflowMenuOpen, state.shouldRestoreOverflowTriggerFocus, useCompactOverflow) {
        if (!state.overflowMenuOpen && state.shouldRestoreOverflowTriggerFocus) {
            state.shouldRestoreOverflowTriggerFocus = false
            if (useCompactOverflow) {
                val _ = state.overflowTriggerFocusRequester.requestFocusSafely()
            }
        }
    }

    val expandedStateLabel = stringResource(UiComponentsR.string.a11y_state_expanded)
    val collapsedStateLabel = stringResource(UiComponentsR.string.a11y_state_collapsed)
    val a11yLabels = FloaterWindowA11yLabels(
        titlebarCd = stringResource(R.string.desktop_floater_titlebar_cd, title),
        geometryCd = stringResource(R.string.desktop_floater_geometry_cd, title),
        moreActionsCd = stringResource(FeatureInventoryR.string.inventory_preview_more_actions),
        geometryStateDescription = if (state.geometryPopoverOpen) expandedStateLabel else collapsedStateLabel,
        overflowStateDescription = if (state.overflowMenuOpen) expandedStateLabel else collapsedStateLabel,
        shadeCd = stringResource(
            if (shaded) R.string.desktop_floater_unshade_cd else R.string.desktop_floater_shade_cd,
            title,
        ),
        shadeStateDescription = if (shaded) collapsedStateLabel else expandedStateLabel,
        minimiseCd = stringResource(R.string.desktop_floater_minimise_cd, title),
        closeCd = stringResource(R.string.desktop_floater_close_cd, title),
        resizeCd = stringResource(R.string.desktop_floater_resize_cd, title),
    )

    val moveCustomActions = buildFloaterMoveCustomActions(
        moveLeftLabel = stringResource(R.string.desktop_floater_move_left_cd),
        moveRightLabel = stringResource(R.string.desktop_floater_move_right_cd),
        moveUpLabel = stringResource(R.string.desktop_floater_move_up_cd),
        moveDownLabel = stringResource(R.string.desktop_floater_move_down_cd),
        currentRect = { state.currentRect },
        currentViewport = { state.currentViewport },
        currentShaded = { state.currentShaded },
        currentHeaderHeightDp = { state.currentShadedHeaderHeightDp },
        onFocus = { state.currentOnFocus() },
        onRectChange = { updated -> state.currentOnRectChange(updated) },
        performUiAudio = { state.currentPerformUiAudio(it) },
    )
    val resizeCustomActions = buildFloaterResizeCustomActions(
        widerLabel = stringResource(R.string.desktop_floater_resize_wider_cd),
        narrowerLabel = stringResource(R.string.desktop_floater_resize_narrower_cd),
        tallerLabel = stringResource(R.string.desktop_floater_resize_taller_cd),
        shorterLabel = stringResource(R.string.desktop_floater_resize_shorter_cd),
        currentRect = { state.currentRect },
        currentViewport = { state.currentViewport },
        currentShaded = { state.currentShaded },
        currentHeaderHeightDp = { state.currentShadedHeaderHeightDp },
        onFocus = { state.currentOnFocus() },
        onRectChange = { updated -> state.currentOnRectChange(updated) },
        performUiAudio = { state.currentPerformUiAudio(it) },
    )

    val isGeometricSteppedChrome = chrome.isGeometricStepped &&
        !isSharpBevel &&
        !chrome.isStargateTacticalFrame &&
        !chrome.isCyberpunkCornerTicksFrame &&
        !chrome.isPipBoyBracketsFrame

    return FloaterWindowFrameSnapshot(
        state = state,
        chrome = chrome,
        isSharpBevel = isSharpBevel,
        sharpBevelFrameInset = sharpBevelFrameInset,
        minTouchTarget = minTouchTarget,
        elbowBadgeHorizontalPadding = elbowBadgeHorizontalPadding,
        elbowBadgeLayout = elbowBadgeLayout,
        useTrafficLightControls = useTrafficLightControls,
        displayTitle = displayTitle,
        headerHeightDp = headerHeightDp,
        shadedOuterHeightDp = shadedOuterHeightDp,
        shadedHeaderHeightDp = shadedHeaderHeightDp,
        clampedRect = clampedRect,
        useCompactOverflow = useCompactOverflow,
        wrapExtraActionToSecondRow = wrapExtraActionToSecondRow,
        isGeometricSteppedChrome = isGeometricSteppedChrome,
        a11yLabels = a11yLabels,
        moveCustomActions = moveCustomActions,
        resizeCustomActions = resizeCustomActions,
    )
}
