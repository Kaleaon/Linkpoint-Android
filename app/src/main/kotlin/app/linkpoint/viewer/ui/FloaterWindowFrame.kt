package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.linkpoint.viewer.R
import app.linkpoint.viewer.layout.LayoutPackStateController
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.DesktopHeaderStyle
import app.linkpoint.viewer.theme.FloaterActionButtonStyle
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedFloaterChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.ui.components.ArtDecoRuleHeaderDivider
import app.linkpoint.viewer.ui.components.DesktopWindowGeometryPopover
import app.linkpoint.viewer.ui.components.MacAquaTrafficLights
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.accessibleOverlayPane
import app.linkpoint.viewer.ui.components.artDecoSteppedFrame
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.bevel3DFrame
import app.linkpoint.viewer.ui.components.buildFloaterMoveCustomActions
import app.linkpoint.viewer.ui.components.buildFloaterResizeCustomActions
import app.linkpoint.viewer.ui.components.cyberpunkCornerTicks
import app.linkpoint.viewer.ui.components.desktopShadow
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.linkpointFocusRing
import app.linkpoint.viewer.ui.components.linkpointFocusable
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.macAquaGel
import app.linkpoint.viewer.ui.components.macAquaPinstripe
import app.linkpoint.viewer.ui.components.macAquaPorcelainSurface
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.resolveRetroBevelPolarity
import app.linkpoint.viewer.ui.components.retroBevelChrome
import app.linkpoint.viewer.ui.components.roundedTactileBevel
import app.linkpoint.viewer.ui.components.stargateTacticalFrameForSurface
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.ui.components.themedInteractiveStateOverlay
import app.linkpoint.viewer.ui.components.themedPointerHoverIcon
import kotlinx.coroutines.CancellationException
import kotlin.math.roundToInt

private const val KEYBOARD_STEP_DP = 16
private const val KEYBOARD_FAST_STEP_DP = 48
internal const val FLOATER_TITLE_MIN_RESERVATION_DP = 64
internal const val FLOATER_EXTRA_ACTION_DEFAULT_WIDTH_DP = 112
internal val FLOATER_RESIZE_EDGE_THICKNESS = 8.dp
internal val FLOATER_RESIZE_CORNER_SIZE = 16.dp

/**
 * Perimeter edge or corner resize zone for a desktop floating window.
 */
internal enum class FloaterResizeEdge(
    val left: Boolean = false,
    val top: Boolean = false,
    val right: Boolean = false,
    val bottom: Boolean = false,
    val testTagPrefix: String,
) {
    LEFT(left = true, testTagPrefix = "floater_resize_left_"),
    RIGHT(right = true, testTagPrefix = "floater_resize_right_"),
    TOP(top = true, testTagPrefix = "floater_resize_top_"),
    BOTTOM(bottom = true, testTagPrefix = "floater_resize_bottom_"),
    TOP_LEFT(left = true, top = true, testTagPrefix = "floater_resize_top_left_"),
    TOP_RIGHT(right = true, top = true, testTagPrefix = "floater_resize_top_right_"),
    BOTTOM_LEFT(left = true, bottom = true, testTagPrefix = "floater_resize_bottom_left_"),
    BOTTOM_RIGHT(right = true, bottom = true, testTagPrefix = "floater_resize_"),
}

/**
 * Pure translation step for titlebar dragging, clamping the resulting rectangle inside [viewport].
 */
internal fun translateFloaterRect(
    rect: LpRect,
    dxDp: Int,
    dyDp: Int,
    viewport: LpViewport,
    shaded: Boolean = false,
    headerHeightDp: Int = LayoutPackStateController.DEFAULT_SHADED_HEADER_HEIGHT_DP,
): LpRect = LayoutPackStateController.enforceFloaterRect(
    rect = rect.copy(
        xDp = rect.xDp + dxDp,
        yDp = rect.yDp + dyDp,
    ),
    viewport = viewport,
    shaded = shaded,
    headerHeightDp = headerHeightDp,
)

/**
 * Pure edge/corner resize step for desktop floating windows.
 *
 * Anchors the opposite edge on west (`left`) and north (`top`) resizes so shrinking to
 * [LayoutPackStateController.MIN_FLOATER_WIDTH_DP] or [LayoutPackStateController.MIN_FLOATER_HEIGHT_DP]
 * (or expanding to the viewport boundary) never drifts the right or bottom edge.
 */
internal fun resizeFloaterRect(
    rect: LpRect,
    edge: FloaterResizeEdge,
    dxDp: Int,
    dyDp: Int,
    viewport: LpViewport,
): LpRect {
    val minW = LayoutPackStateController.MIN_FLOATER_WIDTH_DP.coerceAtMost(viewport.width)
    val minH = LayoutPackStateController.MIN_FLOATER_HEIGHT_DP.coerceAtMost(viewport.height)
    val rightEdge = rect.xDp + rect.widthDp
    val bottomEdge = rect.yDp + rect.heightDp

    val (newX, newWidth) = when {
        edge.left -> {
            val maxX = (rightEdge - minW).coerceAtLeast(0)
            val clampedX = (rect.xDp + dxDp).coerceIn(0, maxX)
            clampedX to (rightEdge - clampedX)
        }

        edge.right -> {
            val maxW = (viewport.width - rect.xDp).coerceAtLeast(minW)
            rect.xDp to (rect.widthDp + dxDp).coerceIn(minW, maxW)
        }

        else -> rect.xDp to rect.widthDp
    }

    val (newY, newHeight) = when {
        edge.top -> {
            val maxY = (bottomEdge - minH).coerceAtLeast(0)
            val clampedY = (rect.yDp + dyDp).coerceIn(0, maxY)
            clampedY to (bottomEdge - clampedY)
        }

        edge.bottom -> {
            val maxH = (viewport.height - rect.yDp).coerceAtLeast(minH)
            rect.yDp to (rect.heightDp + dyDp).coerceIn(minH, maxH)
        }

        else -> rect.yDp to rect.heightDp
    }

    return LayoutPackStateController.enforceFloaterRect(
        rect = LpRect(
            xDp = newX,
            yDp = newY,
            widthDp = newWidth,
            heightDp = newHeight,
        ),
        viewport = viewport,
    )
}

/**
 * Computes whether a floating window's titlebar is too narrow to fit its elbow badge, all visible
 * inline caption buttons at [minTouchTarget], any [extraActionWidth], titlebar gaps/padding, and a
 * minimum [minTitleWidth] reservation for the title text.
 */
internal fun shouldCollapseFloaterCaptionActions(
    floaterWidthDp: Dp,
    chrome: ResolvedFloaterChrome,
    minTouchTarget: Dp,
    elbowBadgeHorizontalPadding: Dp,
    useTrafficLightControls: Boolean,
    canMinimise: Boolean,
    canClose: Boolean,
    layoutDirection: LayoutDirection = LayoutDirection.Ltr,
    minTitleWidth: Dp = FLOATER_TITLE_MIN_RESERVATION_DP.dp,
    extraActionWidth: Dp = 0.dp,
): Boolean {
    val inlineButtonCount = 2 + (if (canMinimise) 1 else 0) + (if (canClose) 1 else 0)
    val buttonsWidth = minTouchTarget * inlineButtonCount
    val elbowBadgeWidth = if (chrome.elbowBadge.visible) {
        chrome.elbowBadge.elbowWidth + (elbowBadgeHorizontalPadding * 2)
    } else {
        0.dp
    }
    val rowChildCount = 2 +
        (if (useTrafficLightControls) 1 else 0) +
        (if (chrome.elbowBadge.visible) 1 else 0) +
        (if (extraActionWidth > 0.dp) 1 else 0)
    val gapsWidth = chrome.titleBarGap * (rowChildCount - 1)
    val horizontalPadding = chrome.titleBarPadding.calculateLeftPadding(layoutDirection) +
        chrome.titleBarPadding.calculateRightPadding(layoutDirection)
    val requiredInlineWidth = horizontalPadding +
        elbowBadgeWidth +
        gapsWidth +
        minTitleWidth +
        buttonsWidth +
        extraActionWidth
    return floaterWidthDp < requiredInlineWidth
}

/**
 * Pure keyboard handler for floating window movement (`Arrow` keys), resizing (`Shift + Arrow`
 * keys), and closing (`Escape`).
 */
internal fun handleFloaterKeyEvent(
    event: KeyEvent,
    rect: LpRect,
    viewport: LpViewport,
    canClose: Boolean,
    resizeOnly: Boolean = false,
    isCaptured: Boolean = true,
    shaded: Boolean = false,
    headerHeightDp: Int = LayoutPackStateController.DEFAULT_SHADED_HEADER_HEIGHT_DP,
    onRectChange: (LpRect) -> Unit,
    onClose: () -> Unit,
): Boolean {
    if (event.type != KeyEventType.KeyDown) return false
    if (event.key == Key.Escape && canClose && !isCaptured) {
        onClose()
        return true
    }
    if (!isCaptured) return false
    val step = if (event.isAltPressed) KEYBOARD_FAST_STEP_DP else KEYBOARD_STEP_DP
    val isResize = resizeOnly || event.isShiftPressed
    val isHeightResize = isResize && (event.key == Key.DirectionUp || event.key == Key.DirectionDown)
    val next = when (event.key) {
        Key.DirectionLeft -> if (isResize) rect.copy(widthDp = rect.widthDp - step) else rect.copy(xDp = rect.xDp - step)
        Key.DirectionRight -> if (isResize) rect.copy(widthDp = rect.widthDp + step) else rect.copy(xDp = rect.xDp + step)
        Key.DirectionUp -> if (isResize) rect.copy(heightDp = rect.heightDp - step) else rect.copy(yDp = rect.yDp - step)
        Key.DirectionDown -> if (isResize) rect.copy(heightDp = rect.heightDp + step) else rect.copy(yDp = rect.yDp + step)
        else -> return false
    }
    val clamped = LayoutPackStateController.enforceFloaterRect(
        rect = next,
        viewport = viewport,
        shaded = shaded && !isHeightResize,
        headerHeightDp = headerHeightDp,
    )
    if (clamped != rect) {
        onRectChange(clamped)
    }
    return true
}

/**
 * Resolved WCAG 2.1 AA non-text (`>= 3.0:1`) corner tick colors for Cyberpunk floating windows,
 * contrasting [topColor] against the opaque titlebar background and [bottomColor] against the
 * window body surface (or the opaque titlebar background when shaded).
 */
@Immutable
internal data class CyberpunkFloaterTickColors(
    val topColor: Color,
    val bottomColor: Color,
)

/**
 * Pure, JVM-testable resolver for [FloaterWindowFrame] Cyberpunk corner ticks, mirroring the
 * dual-zone surface clamping of `stargateTacticalFrameForSurface`.
 */
internal fun resolveCyberpunkFloaterTickColors(
    colorScheme: ColorScheme,
    windowSurface: Color,
    titleBarBackground: Color,
    isFocused: Boolean,
    shaded: Boolean = false,
    highContrast: Boolean = false,
): CyberpunkFloaterTickColors {
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val accent = if (isFocused) colorScheme.primary else colorScheme.outlineVariant
    val opaqueWindowSurface = windowSurface.copy(alpha = 1f)
    val opaqueTitleBarBackground = ColorContrast.compositeOver(
        foreground = titleBarBackground,
        background = opaqueWindowSurface,
    )
    val bottomSurface = if (shaded) opaqueTitleBarBackground else opaqueWindowSurface
    return CyberpunkFloaterTickColors(
        topColor = ColorContrast.ensureMinContrast(
            fg = accent,
            bg = opaqueTitleBarBackground,
            minRatio = chromeFloor,
        ),
        bottomColor = ColorContrast.ensureMinContrast(
            fg = accent,
            bg = bottomSurface,
            minRatio = chromeFloor,
        ),
    )
}

/**
 * Resolves the outer `ThemedSurface` border for [FloaterWindowFrame], omitting [ResolvedFloaterChrome.border]
 * for glossy chrome (which draws its own specular rim), frosted glass chrome (which draws its own
 * AGSL rim), Stargate tactical frames (which draw chamfered corner brackets and chevron notches
 * via `stargateTacticalFrameForSurface`), and Art Deco geometric stepped frames (which draw their
 * own double-rule frame via `artDecoSteppedFrame`).
 */
internal fun resolveFloaterSurfaceBorder(
    chrome: ResolvedFloaterChrome,
    isGlossChrome: Boolean,
    isFrostedChrome: Boolean = false,
    isGeometricSteppedChrome: Boolean = false,
): BorderStroke? = if (isGlossChrome || isFrostedChrome || chrome.isStargateTacticalFrame || isGeometricSteppedChrome) {
    null
} else {
    chrome.border
}

/**
 * Resolves the effective shadow elevation for [FloaterWindowFrame], adding [dragElevationDelta]
 * while the window is actively being moved by its titlebar or resized from its corner handle.
 */
internal fun resolveFloaterEffectiveElevation(
    baseElevation: Dp,
    isDragging: Boolean,
    dragElevationDelta: Dp,
): Dp = if (isDragging) baseElevation + dragElevationDelta else baseElevation

/**
 * Resolves the title [TextStyle] for [FloaterWindowFrame] from [chrome], [look], and [baseStyle].
 * [DesktopHeaderStyle.EDITORIAL] uses serif [ResolvedLook.bodyFontFamily] (`Source Serif 4`),
 * [FontWeight.SemiBold], tight `-0.25.sp` tracking, and `1.12x` line height on the compact
 * `titleSmall` scale so titles fit inside the `26.dp` Press title bar without clipping.
 */
internal fun resolveFloaterTitleTextStyle(
    chrome: ResolvedFloaterChrome,
    look: ResolvedLook,
    baseStyle: TextStyle,
): TextStyle = when {
    chrome.useMonospaceTitle -> baseStyle.copy(
        fontFamily = look.monoFontFamily,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = chrome.titleLetterSpacingEm.em,
    )

    chrome.headerStyle == DesktopHeaderStyle.EDITORIAL -> {
        val fontSize = baseStyle.fontSize
        baseStyle.copy(
            fontFamily = look.bodyFontFamily,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.25f).sp,
            lineHeight = if (fontSize.isSp) (fontSize.value * 1.12f).sp else baseStyle.lineHeight,
        )
    }

    else -> baseStyle.copy(
        fontWeight = FontWeight.SemiBold,
        letterSpacing = chrome.titleLetterSpacingEm.em,
    )
}

/**
 * Overlapping desktop floating window frame matching `FloatersDesktop.jsx` and `FloaterWindow.jsx`.
 *
 * Supports pointer drag on the titlebar, bottom-right pointer resize handle, keyboard move/resize,
 * z-order elevation on pointer down or focus, double-click shade rollup, minimize, and close, while
 * consuming all pointer events so interacting with a floater never rotates the 3D world behind it.
 */
@Composable
internal fun FloaterWindowFrame(
    panelId: String,
    title: String,
    rect: LpRect,
    viewport: LpViewport,
    stackIndex: Int,
    isFocused: Boolean,
    shaded: Boolean,
    canMinimise: Boolean,
    canClose: Boolean,
    onFocus: () -> Unit,
    onRectChange: (LpRect) -> Unit,
    onToggleShade: () -> Unit,
    onMinimise: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onResetRect: (() -> Unit)? = null,
    onTransientRectChange: ((LpRect) -> Unit)? = null,
    onRectCommit: (() -> Unit)? = null,
    focusRequester: FocusRequester = remember(panelId) { FocusRequester() },
    onComposeFocusChanged: ((Boolean) -> Unit)? = null,
    titleBarExtraAction: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current

    val currentRect by rememberUpdatedState(rect)
    val currentViewport by rememberUpdatedState(viewport)
    val currentShaded by rememberUpdatedState(shaded)
    val currentOnFocus by rememberUpdatedState(onFocus)
    val currentOnRectChange by rememberUpdatedState(onRectChange)
    val currentOnTransientRectChange by rememberUpdatedState(onTransientRectChange)
    val currentOnRectCommit by rememberUpdatedState(onRectCommit)
    val currentOnToggleShade by rememberUpdatedState(onToggleShade)
    val currentOnClose by rememberUpdatedState(onClose)
    val currentOnComposeFocusChanged by rememberUpdatedState(onComposeFocusChanged)
    var hasComposeFocus by remember(panelId) { mutableStateOf(false) }
    var wasFocusedBeforeShade by remember(panelId) { mutableStateOf(false) }

    SideEffect {
        if (!shaded) {
            wasFocusedBeforeShade = hasComposeFocus
        }
    }

    LaunchedEffect(shaded) {
        if (shaded && wasFocusedBeforeShade && !hasComposeFocus) {
            val _ = runCatching { focusRequester.requestFocus() }
                .onFailure { if (it is CancellationException) throw it }
        }
    }

    DisposableEffect(panelId) {
        onDispose {
            if (hasComposeFocus) {
                hasComposeFocus = false
                currentOnComposeFocusChanged?.invoke(false)
            }
        }
    }

    val chrome = look.resolveFloaterChrome(isActive = isFocused, isShaded = shaded)
    val minTouchTarget = look.densityTokens.minTouchTarget
    val elbowBadgeHorizontalPadding = look.lcars.headerHorizontalPadding
    val useTrafficLightControls = chrome.actionButtonStyle == FloaterActionButtonStyle.TRAFFIC_LIGHT
    val displayTitle = if (look.uppercaseLabels) title.uppercase() else title
    val headerHeightDp = maxOf(chrome.titleBarHeight, minTouchTarget)
    val shadedHeaderHeightDp = headerHeightDp.value.roundToInt().coerceAtLeast(1)
    val currentShadedHeaderHeightDp by rememberUpdatedState(shadedHeaderHeightDp)
    val clampedRect = LayoutPackStateController.enforceFloaterRect(
        rect = rect,
        viewport = viewport,
        shaded = shaded,
        headerHeightDp = shadedHeaderHeightDp,
    )
    val hasExtraAction = titleBarExtraAction != null
    var measuredExtraActionWidthDp by remember(panelId, hasExtraAction) { mutableStateOf<Dp?>(null) }
    val extraActionReservedWidth = if (hasExtraAction) {
        measuredExtraActionWidthDp ?: FLOATER_EXTRA_ACTION_DEFAULT_WIDTH_DP.dp
    } else {
        0.dp
    }
    val useCompactOverflow = shouldCollapseFloaterCaptionActions(
        floaterWidthDp = clampedRect.widthDp.dp,
        chrome = chrome,
        minTouchTarget = minTouchTarget,
        elbowBadgeHorizontalPadding = elbowBadgeHorizontalPadding,
        useTrafficLightControls = useTrafficLightControls,
        canMinimise = canMinimise,
        canClose = canClose,
        layoutDirection = layoutDirection,
        extraActionWidth = extraActionReservedWidth,
    )
    val containerSizeModifier = if (shaded) Modifier.fillMaxWidth() else Modifier.fillMaxSize()
    val initialClampedRect = remember(panelId) { clampedRect }
    var geometryPopoverOpen by remember(panelId) { mutableStateOf(false) }
    var shouldRestoreGeometryTriggerFocus by remember(panelId) { mutableStateOf(false) }
    val geometryTriggerFocusRequester = remember(panelId) { FocusRequester() }
    var overflowMenuOpen by remember(panelId) { mutableStateOf(false) }
    var shouldRestoreOverflowTriggerFocus by remember(panelId) { mutableStateOf(false) }
    val overflowTriggerFocusRequester = remember(panelId) { FocusRequester() }

    LaunchedEffect(useCompactOverflow) {
        if (!useCompactOverflow && overflowMenuOpen) {
            overflowMenuOpen = false
        }
    }

    LaunchedEffect(geometryPopoverOpen, shouldRestoreGeometryTriggerFocus, useCompactOverflow) {
        if (!geometryPopoverOpen && shouldRestoreGeometryTriggerFocus) {
            shouldRestoreGeometryTriggerFocus = false
            if (useCompactOverflow) {
                overflowTriggerFocusRequester.requestFocus()
            } else {
                geometryTriggerFocusRequester.requestFocus()
            }
        }
    }

    LaunchedEffect(overflowMenuOpen, shouldRestoreOverflowTriggerFocus, useCompactOverflow) {
        if (!overflowMenuOpen && shouldRestoreOverflowTriggerFocus) {
            shouldRestoreOverflowTriggerFocus = false
            if (useCompactOverflow) {
                overflowTriggerFocusRequester.requestFocus()
            }
        }
    }

    val titlebarCd = stringResource(R.string.desktop_floater_titlebar_cd, title)
    val geometryCd = stringResource(R.string.desktop_floater_geometry_cd, title)
    val moreActionsCd = stringResource(R.string.inventory_preview_more_actions)
    val expandedStateLabel = stringResource(R.string.a11y_state_expanded)
    val collapsedStateLabel = stringResource(R.string.a11y_state_collapsed)
    val geometryStateDescription = if (geometryPopoverOpen) expandedStateLabel else collapsedStateLabel
    val overflowStateDescription = if (overflowMenuOpen) expandedStateLabel else collapsedStateLabel
    val shadeCd = stringResource(
        if (shaded) R.string.desktop_floater_unshade_cd else R.string.desktop_floater_shade_cd,
        title,
    )
    val shadeStateDescription = if (shaded) collapsedStateLabel else expandedStateLabel
    val minimiseCd = stringResource(R.string.desktop_floater_minimise_cd, title)
    val closeCd = stringResource(R.string.desktop_floater_close_cd, title)
    val resizeCd = stringResource(R.string.desktop_floater_resize_cd, title)
    val moveLeftLabel = stringResource(R.string.desktop_floater_move_left_cd)
    val moveRightLabel = stringResource(R.string.desktop_floater_move_right_cd)
    val moveUpLabel = stringResource(R.string.desktop_floater_move_up_cd)
    val moveDownLabel = stringResource(R.string.desktop_floater_move_down_cd)
    val widerLabel = stringResource(R.string.desktop_floater_resize_wider_cd)
    val narrowerLabel = stringResource(R.string.desktop_floater_resize_narrower_cd)
    val tallerLabel = stringResource(R.string.desktop_floater_resize_taller_cd)
    val shorterLabel = stringResource(R.string.desktop_floater_resize_shorter_cd)

    val moveCustomActions = buildFloaterMoveCustomActions(
        moveLeftLabel = moveLeftLabel,
        moveRightLabel = moveRightLabel,
        moveUpLabel = moveUpLabel,
        moveDownLabel = moveDownLabel,
        currentRect = { currentRect },
        currentViewport = { currentViewport },
        currentShaded = { currentShaded },
        currentHeaderHeightDp = { currentShadedHeaderHeightDp },
        onFocus = { currentOnFocus() },
        onRectChange = { updated -> currentOnRectChange(updated) },
    )
    val resizeCustomActions = buildFloaterResizeCustomActions(
        widerLabel = widerLabel,
        narrowerLabel = narrowerLabel,
        tallerLabel = tallerLabel,
        shorterLabel = shorterLabel,
        currentRect = { currentRect },
        currentViewport = { currentViewport },
        currentShaded = { currentShaded },
        currentHeaderHeightDp = { currentShadedHeaderHeightDp },
        onFocus = { currentOnFocus() },
        onRectChange = { updated -> currentOnRectChange(updated) },
    )

    val offsetXPx = with(density) { clampedRect.xDp.dp.roundToPx() }
    val offsetYPx = with(density) { clampedRect.yDp.dp.roundToPx() }
    val performUiAudio = rememberUiAudioPerformer()
    val currentPerformUiAudio by rememberUpdatedState(performUiAudio)
    val focusInteractionSource = remember(panelId) { MutableInteractionSource() }
    var focusedByPointer by remember(panelId) { mutableStateOf(false) }

    Box(
        modifier = modifier
            .offset { IntOffset(offsetXPx, offsetYPx) }
            .zIndex(stackIndex.toFloat())
            .width(clampedRect.widthDp.dp)
            .then(
                if (shaded) {
                    Modifier.heightIn(min = headerHeightDp)
                } else {
                    Modifier.height(clampedRect.heightDp.dp)
                },
            )
            .accessibleOverlayPane(title)
            .focusRequester(focusRequester)
            .onFocusChanged { focusState ->
                val focused = focusState.hasFocus
                if (!focusState.isFocused) {
                    focusedByPointer = false
                }
                if (hasComposeFocus != focused) {
                    hasComposeFocus = focused
                    currentOnComposeFocusChanged?.invoke(focused)
                }
                if (focused) currentOnFocus()
            }
            .then(
                if (focusedByPointer) {
                    Modifier
                } else {
                    Modifier.linkpointFocusRing(
                        interactionSource = focusInteractionSource,
                        shape = chrome.shape,
                    )
                },
            )
            .focusable(interactionSource = focusInteractionSource)
            .onKeyEvent { event ->
                handleFloaterKeyEvent(
                    event = event,
                    rect = currentRect,
                    viewport = currentViewport,
                    canClose = canClose,
                    isCaptured = false,
                    shaded = currentShaded,
                    headerHeightDp = currentShadedHeaderHeightDp,
                    onRectChange = currentOnRectChange,
                    onClose = {
                        currentPerformUiAudio(UiInteractionSound.DRAWER_CLOSE)
                        currentOnClose()
                    },
                )
            }
            .pointerInput(panelId) {
                awaitEachGesture {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.type == PointerEventType.Press) {
                        currentOnFocus()
                        if (!hasComposeFocus) {
                            focusedByPointer = true
                            val _ = runCatching { focusRequester.requestFocus() }
                                .onFailure { if (it is CancellationException) throw it }
                        }
                    }
                    // Consume any unconsumed events in Main pass (after children) so drags/scrolls never leak to the 3D world.
                    while (true) {
                        val mainEvent = awaitPointerEvent(PointerEventPass.Main)
                        mainEvent.changes.forEach { change ->
                            if (!change.isConsumed) change.consume()
                        }
                        if (mainEvent.changes.none { it.pressed }) break
                    }
                }
            }
            .testTag("desktop_floater_$panelId"),
    ) {
        val glassEnabled = LocalGlassEffectsEnabled.current
        val stateTokens = rememberThemedControlStateTokens()
        var isMoving by remember(panelId) { mutableStateOf(false) }
        var activeResizeEdge by remember(panelId) { mutableStateOf<FloaterResizeEdge?>(null) }
        val isResizing = activeResizeEdge != null
        val isDraggingWindow = isMoving || isResizing
        val titlebarInteractionSource = remember(panelId) { MutableInteractionSource() }
        val isTitlebarHovered by titlebarInteractionSource.collectIsHoveredAsState()
        // Resting shadow is rendered by desktopShadow; only add Surface shadowElevation lift while dragging.
        val effectiveElevation = resolveFloaterEffectiveElevation(
            baseElevation = 0.dp,
            isDragging = isDraggingWindow,
            dragElevationDelta = stateTokens.dragElevationDelta,
        )
        val isSharpBevel = LookResolver.isSharpBevel(layout) || chrome.isBevelFrame
        val isRoundedBevel = look.surfaceTreatment == SurfaceTreatment.BEVEL && !isSharpBevel
        val isMacAqua = layout.navChrome == NavChrome.MAC_AQUA
        val isGlossChrome = look.surfaceTreatment == SurfaceTreatment.GLOSS && glassEnabled
        val isFrostedChrome = look.surfaceTreatment == SurfaceTreatment.FROSTED && glassEnabled
        val titleBarBackground = if (chrome.isGlassChrome && !glassEnabled) {
            chrome.titleBarBackground.copy(alpha = 1f)
        } else {
            chrome.titleBarBackground
        }
        val isGeometricSteppedChrome = chrome.isGeometricStepped &&
            !isSharpBevel &&
            !chrome.isStargateTacticalFrame &&
            !chrome.isCyberpunkCornerTicksFrame
        val isMacAquaChrome = chrome.isMacAquaChrome
        val stargateAccentColor = if (isFocused) cs.primary else cs.outlineVariant
        val artDecoAccentColor = (chrome.border?.brush as? SolidColor)?.value
            ?: if (isFocused) cs.primary else cs.outlineVariant
        ThemedSurface(
            role = ThemedSurfaceRole.PANEL,
            shape = chrome.shape,
            containerColor = chrome.windowSurface,
            contentColor = cs.onSurface,
            border = resolveFloaterSurfaceBorder(
                chrome = chrome,
                isGlossChrome = isGlossChrome,
                isFrostedChrome = isFrostedChrome,
                isGeometricSteppedChrome = isGeometricSteppedChrome,
            ),
            borderColor = null,
            useDefaultBorder = false,
            shadowElevation = effectiveElevation,
            applySurfaceTreatment = !isMacAquaChrome,
            modifier = containerSizeModifier
                .desktopShadow(spec = chrome.shadow, shape = chrome.shape)
                .themedInteractiveStateOverlay(
                    tokens = stateTokens,
                    shape = chrome.shape,
                    enabled = true,
                    dragged = isDraggingWindow,
                    borderWidth = look.emphasisBorderWidth((chrome.borderWidth + 1.dp).coerceAtLeast(2.dp)),
                )
                .then(
                    when {
                        chrome.isStargateTacticalFrame -> {
                            Modifier.stargateTacticalFrameForSurface(
                                accentColor = stargateAccentColor,
                                containerColor = if (shaded) titleBarBackground else chrome.windowSurface,
                                topSurfaceColor = titleBarBackground,
                                colorScheme = cs,
                                chamferSize = if (shaded) 4.dp else 6.dp,
                                showChevronNotches = !shaded && clampedRect.widthDp >= 240,
                            )
                        }

                        isMacAquaChrome -> {
                            Modifier.macAquaPorcelainSurface(
                                cornerRadius = if (shaded) layout.cornerSmall else layout.cornerMedium,
                            )
                        }

                        chrome.isCyberpunkCornerTicksFrame -> {
                            val tickColors = resolveCyberpunkFloaterTickColors(
                                colorScheme = cs,
                                windowSurface = chrome.windowSurface,
                                titleBarBackground = titleBarBackground,
                                isFocused = isFocused,
                                shaded = shaded,
                                highContrast = LocalLinkpointLook.current.highContrast,
                            )
                            Modifier
                                .cyberpunkCornerTicks(
                                    color = tickColors.bottomColor,
                                    cutSize = if (shaded) 4.dp else 6.dp,
                                    topColor = tickColors.topColor,
                                )
                                .testTag("floater_cyberpunk_frame_$panelId")
                        }

                        isGeometricSteppedChrome -> {
                            Modifier
                                .artDecoSteppedFrame(
                                    fallbackAccent = artDecoAccentColor,
                                    outerStrokeWidth = chrome.borderWidth,
                                    isFocused = isFocused,
                                    surfaceBackground = if (shaded) titleBarBackground else chrome.windowSurface,
                                )
                                .testTag("floater_art_deco_frame_$panelId")
                        }

                        else -> Modifier
                    },
                ),
        ) {
            Column(modifier = containerSizeModifier) {
                var lastTitlebarTapUptimeMs by remember(panelId) { mutableLongStateOf(0L) }
                val titlebarFocusShape = if (shaded) chrome.shape else RectangleShape
                val wc = look.desktopAdaptation.windowChrome
                val titleBarCornerRadius = if (LookResolver.usesFrostedCapsuleFloaterCorners(layout)) {
                    (if (shaded) layout.cornerSmall else layout.cornerLarge).coerceAtLeast(0.dp)
                } else {
                    (if (shaded) wc.panelRadius * 0.8f else wc.panelRadius)
                        .takeIf { it > 0.dp }
                        ?: if (shaded) layout.cornerSmall else layout.cornerMedium
                }
                val headerDecorationModifier = when {
                    isSharpBevel -> Modifier.bevel3DFrame(sunken = false, doubleBevel = false)

                    isRoundedBevel -> Modifier.roundedTactileBevel(
                        cornerRadius = titleBarCornerRadius,
                        bottomCornerRadius = if (shaded) titleBarCornerRadius else 0.dp,
                        raised = true,
                        drawRim = false,
                    )

                    isFrostedChrome ->
                        Modifier
                            .background(titleBarBackground)
                            .drawBehind {
                                drawLine(
                                    color = chrome.titleBarForeground.copy(alpha = 0.24f),
                                    start = Offset(0f, 0.5.dp.toPx()),
                                    end = Offset(size.width, 0.5.dp.toPx()),
                                    strokeWidth = 1.dp.toPx(),
                                )
                            }

                    isMacAquaChrome || isMacAqua -> Modifier.macAquaPinstripe(
                        base = titleBarBackground,
                        stripeColor = chrome.titleBarForeground,
                    )

                    else -> when (chrome.headerStyle) {
                        DesktopHeaderStyle.GLASS -> Modifier.drawBehind {
                            drawLine(
                                color = chrome.titleBarForeground.copy(alpha = 0.24f),
                                start = Offset(0f, 0.5.dp.toPx()),
                                end = Offset(size.width, 0.5.dp.toPx()),
                                strokeWidth = 1.dp.toPx(),
                            )
                        }

                        DesktopHeaderStyle.RULE -> Modifier.drawBehind {
                            val stroke = (if (chrome.isActive) 2.dp else 1.dp).toPx()
                            drawLine(
                                color = chrome.headerAccentRuleColor,
                                start = Offset(0f, size.height - stroke / 2f),
                                end = Offset(size.width, size.height - stroke / 2f),
                                strokeWidth = stroke,
                            )
                        }

                        DesktopHeaderStyle.EDITORIAL -> Modifier.drawBehind {
                            val primaryStroke = 1.5.dp.toPx()
                            val secondaryStroke = 0.5.dp.toPx()
                            val gap = 2.dp.toPx()
                            val inset = 8.dp.toPx()
                            val endX = (size.width - inset).coerceAtLeast(inset)
                            val secondaryY = size.height - secondaryStroke / 2f
                            val primaryY = size.height - secondaryStroke - gap - primaryStroke / 2f
                            drawLine(
                                color = chrome.headerAccentRuleColor,
                                start = Offset(inset, primaryY),
                                end = Offset(endX, primaryY),
                                strokeWidth = primaryStroke,
                            )
                            drawLine(
                                color = chrome.headerSecondaryRuleColor,
                                start = Offset(inset, secondaryY),
                                end = Offset(endX, secondaryY),
                                strokeWidth = secondaryStroke,
                            )
                        }

                        DesktopHeaderStyle.TERMINAL_BAR -> Modifier.drawBehind {
                            val stroke = 1.dp.toPx()
                            drawLine(
                                color = chrome.headerAccentRuleColor,
                                start = Offset(0f, size.height - stroke / 2f),
                                end = Offset(size.width, size.height - stroke / 2f),
                                strokeWidth = stroke,
                            )
                        }

                        DesktopHeaderStyle.GEOMETRIC_STEPPED,
                        DesktopHeaderStyle.LCARS_ELBOW,
                        DesktopHeaderStyle.FLAT,
                        DesktopHeaderStyle.STANDARD,
                        -> Modifier
                    }
                }
                val titleTextStyle = resolveFloaterTitleTextStyle(
                    chrome = chrome,
                    look = look,
                    baseStyle = MaterialTheme.typography.titleSmall,
                )
                val renderedTitle = if (chrome.headerStyle == DesktopHeaderStyle.TERMINAL_BAR) {
                    "> $displayTitle"
                } else {
                    displayTitle
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = headerHeightDp)
                        .height(IntrinsicSize.Min)
                        .then(
                            if (isMacAquaChrome || isMacAqua || isFrostedChrome) {
                                Modifier
                            } else {
                                Modifier.background(titleBarBackground)
                            },
                        )
                        .then(headerDecorationModifier)
                        .hoverable(interactionSource = titlebarInteractionSource, enabled = true)
                        .themedPointerHoverIcon(enabled = true, icon = PointerIcon.Hand)
                        .themedInteractiveStateOverlay(
                            tokens = stateTokens,
                            shape = titlebarFocusShape,
                            enabled = true,
                            hovered = isTitlebarHovered,
                            dragged = isMoving,
                            drawBorder = false,
                        )
                        .padding(chrome.titleBarPadding)
                        .linkpointDpadCapture(
                            shape = titlebarFocusShape,
                            onCapturedKeyEvent = { event ->
                                handleFloaterKeyEvent(
                                    event = event,
                                    rect = currentRect,
                                    viewport = currentViewport,
                                    canClose = canClose,
                                    isCaptured = true,
                                    shaded = currentShaded,
                                    headerHeightDp = currentShadedHeaderHeightDp,
                                    onRectChange = currentOnRectChange,
                                    onClose = currentOnClose,
                                )
                            },
                        )
                        .semantics {
                            contentDescription = titlebarCd
                            customActions = moveCustomActions
                        }
                        .pointerInput(panelId) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                currentOnFocus()
                                var dragAccumX = 0f
                                var dragAccumY = 0f
                                var runningRect = currentRect
                                var dragged = false
                                var emittedDragUpdate = false
                                var totalDragPx = 0f
                                val slopPx = viewConfiguration.touchSlop
                                try {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Main)
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!change.pressed) {
                                            if (!dragged && !change.isConsumed) {
                                                val nowMs = change.uptimeMillis
                                                val isDoubleTap = lastTitlebarTapUptimeMs > 0L &&
                                                    (nowMs - lastTitlebarTapUptimeMs) in 1L..viewConfiguration.doubleTapTimeoutMillis
                                                if (isDoubleTap) {
                                                    lastTitlebarTapUptimeMs = 0L
                                                    currentPerformUiAudio(UiInteractionSound.SELECTION_TICK)
                                                    currentOnToggleShade()
                                                } else {
                                                    lastTitlebarTapUptimeMs = nowMs
                                                }
                                            }
                                            change.consume()
                                            break
                                        }
                                        val delta = change.position - change.previousPosition
                                        if (!dragged) {
                                            totalDragPx += delta.getDistance()
                                            if (totalDragPx >= slopPx) {
                                                dragged = true
                                                isMoving = true
                                                runningRect = currentRect
                                            }
                                        }
                                        if (dragged && (delta.x != 0f || delta.y != 0f)) {
                                            change.consume()
                                            dragAccumX += with(density) { delta.x.toDp().value }
                                            dragAccumY += with(density) { delta.y.toDp().value }
                                            val dx = dragAccumX.roundToInt()
                                            val dy = dragAccumY.roundToInt()
                                            if (dx != 0 || dy != 0) {
                                                dragAccumX -= dx
                                                dragAccumY -= dy
                                                val clamped = translateFloaterRect(
                                                    rect = runningRect,
                                                    dxDp = dx,
                                                    dyDp = dy,
                                                    viewport = currentViewport,
                                                    shaded = currentShaded,
                                                    headerHeightDp = currentShadedHeaderHeightDp,
                                                )
                                                runningRect = clamped
                                                (currentOnTransientRectChange ?: currentOnRectChange).invoke(clamped)
                                                emittedDragUpdate = true
                                            }
                                        }
                                    }
                                } finally {
                                    isMoving = false
                                    if (emittedDragUpdate) {
                                        currentOnRectCommit?.invoke()
                                    }
                                }
                            }
                        }
                        .testTag("floater_titlebar_$panelId"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(chrome.titleBarGap),
                ) {
                    if (useTrafficLightControls && (!useCompactOverflow || canClose)) {
                        FloaterAquaTrafficLightsRow(
                            panelId = panelId,
                            chrome = chrome,
                            isFocused = isFocused,
                            canClose = canClose,
                            canMinimise = canMinimise && !useCompactOverflow,
                            showShade = !useCompactOverflow,
                            closeCd = closeCd,
                            minimiseCd = minimiseCd,
                            shadeCd = shadeCd,
                            shadeStateDescription = shadeStateDescription,
                            onClose = onClose,
                            onMinimise = onMinimise,
                            onFocus = onFocus,
                            onToggleShade = onToggleShade,
                        )
                    }
                    if (chrome.elbowBadge.visible) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .widthIn(min = chrome.elbowBadge.elbowWidth)
                                .clip(chrome.elbowBadge.shape)
                                .background(chrome.elbowBadge.background, chrome.elbowBadge.shape)
                                .padding(horizontal = elbowBadgeHorizontalPadding)
                                .semantics(mergeDescendants = true) {}
                                .testTag("floater_elbow_badge_$panelId"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = chrome.elbowBadge.label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = chrome.elbowBadge.foreground,
                                letterSpacing = chrome.elbowBadge.letterSpacingEm.em,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (isMacAqua && !useTrafficLightControls) {
                        MacAquaTrafficLights()
                    }
                    Text(
                        text = renderedTitle,
                        style = titleTextStyle,
                        color = chrome.titleBarForeground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .linkpointHeading()
                            .testTag("floater_title_$panelId"),
                    )
                    if (titleBarExtraAction != null) {
                        Box(
                            modifier = Modifier.onSizeChanged { size ->
                                if (size.width > 0) {
                                    val measured = with(density) { size.width.toDp() }
                                    if (measuredExtraActionWidthDp != measured) {
                                        measuredExtraActionWidthDp = measured
                                    }
                                }
                            },
                        ) {
                            titleBarExtraAction()
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (useCompactOverflow) {
                            Box {
                                FloaterCaptionButton(
                                    chrome = chrome,
                                    icon = LinkpointIcons.Action.MoreVertical,
                                    contentDescription = moreActionsCd,
                                    stateDescription = overflowStateDescription,
                                    chromeTestTag = "floater_overflow_chrome_$panelId",
                                    sound = UiInteractionSound.SELECTION_TICK,
                                    onClick = {
                                        onFocus()
                                        if (overflowMenuOpen) {
                                            overflowMenuOpen = false
                                            shouldRestoreOverflowTriggerFocus = true
                                        } else {
                                            overflowMenuOpen = true
                                        }
                                    },
                                    modifier = Modifier
                                        .focusRequester(overflowTriggerFocusRequester)
                                        .testTag("floater_overflow_$panelId"),
                                )
                                ThemedDropdownMenu(
                                    expanded = overflowMenuOpen,
                                    onDismissRequest = {
                                        overflowMenuOpen = false
                                        shouldRestoreOverflowTriggerFocus = true
                                    },
                                    modifier = Modifier.testTag("floater_overflow_menu_$panelId"),
                                ) {
                                    ThemedDropdownMenuItem(
                                        text = { Text(text = geometryCd) },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = LinkpointIcons.Action.MoveObject,
                                                contentDescription = null,
                                            )
                                        },
                                        playInteractionSound = false,
                                        stateDescription = geometryStateDescription,
                                        onClick = {
                                            onFocus()
                                            overflowMenuOpen = false
                                            geometryPopoverOpen = true
                                        },
                                        modifier = Modifier
                                            .defaultMinSize(minWidth = minTouchTarget, minHeight = minTouchTarget)
                                            .testTag("floater_overflow_geometry_$panelId"),
                                    )
                                    ThemedDropdownMenuItem(
                                        text = { Text(text = shadeCd) },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = if (shaded) LinkpointIcons.Nav.ChevronDown else LinkpointIcons.Nav.ChevronUp,
                                                contentDescription = null,
                                            )
                                        },
                                        stateDescription = shadeStateDescription,
                                        sound = UiInteractionSound.SELECTION_TICK,
                                        onClick = {
                                            onFocus()
                                            overflowMenuOpen = false
                                            shouldRestoreOverflowTriggerFocus = true
                                            onToggleShade()
                                        },
                                        modifier = Modifier
                                            .defaultMinSize(minWidth = minTouchTarget, minHeight = minTouchTarget)
                                            .testTag("floater_overflow_shade_$panelId"),
                                    )
                                    if (canMinimise) {
                                        ThemedDropdownMenuItem(
                                            text = { Text(text = minimiseCd) },
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = LinkpointIcons.Action.Decrease,
                                                    contentDescription = null,
                                                )
                                            },
                                            sound = UiInteractionSound.DRAWER_CLOSE,
                                            onClick = {
                                                overflowMenuOpen = false
                                                shouldRestoreOverflowTriggerFocus = true
                                                onMinimise()
                                            },
                                            modifier = Modifier
                                                .defaultMinSize(minWidth = minTouchTarget, minHeight = minTouchTarget)
                                                .testTag("floater_overflow_minimise_$panelId"),
                                        )
                                    }
                                }
                                if (geometryPopoverOpen) {
                                    DesktopWindowGeometryPopover(
                                        panelId = panelId,
                                        windowTitle = title,
                                        rect = currentRect,
                                        viewport = currentViewport,
                                        onFocus = { currentOnFocus() },
                                        onRectChange = { updated -> currentOnRectChange(updated) },
                                        onReset = {
                                            if (onResetRect != null) {
                                                onResetRect()
                                            } else {
                                                currentOnRectChange(
                                                    LayoutPackStateController.enforceFloaterRect(
                                                        initialClampedRect,
                                                        currentViewport,
                                                    ),
                                                )
                                            }
                                        },
                                        onDismiss = {
                                            geometryPopoverOpen = false
                                            shouldRestoreGeometryTriggerFocus = true
                                        },
                                        shaded = shaded,
                                        headerHeightDp = shadedHeaderHeightDp,
                                    )
                                }
                            }
                            if (canClose && !useTrafficLightControls) {
                                FloaterCaptionButton(
                                    chrome = chrome,
                                    icon = LinkpointIcons.Action.Close,
                                    contentDescription = closeCd,
                                    chromeTestTag = "floater_close_chrome_$panelId",
                                    sound = UiInteractionSound.DRAWER_CLOSE,
                                    onClick = onClose,
                                    modifier = Modifier.testTag("floater_close_$panelId"),
                                )
                            }
                        } else {
                            Box {
                                FloaterCaptionButton(
                                    chrome = chrome,
                                    icon = LinkpointIcons.Action.MoveObject,
                                    contentDescription = geometryCd,
                                    stateDescription = geometryStateDescription,
                                    chromeTestTag = "floater_geometry_chrome_$panelId",
                                    sound = if (geometryPopoverOpen) UiInteractionSound.DRAWER_CLOSE else null,
                                    onClick = {
                                        onFocus()
                                        if (geometryPopoverOpen) {
                                            geometryPopoverOpen = false
                                            shouldRestoreGeometryTriggerFocus = true
                                        } else {
                                            geometryPopoverOpen = true
                                        }
                                    },
                                    modifier = Modifier
                                        .focusRequester(geometryTriggerFocusRequester)
                                        .testTag("floater_geometry_$panelId"),
                                )
                                if (geometryPopoverOpen) {
                                    DesktopWindowGeometryPopover(
                                        panelId = panelId,
                                        windowTitle = title,
                                        rect = currentRect,
                                        viewport = currentViewport,
                                        onFocus = { currentOnFocus() },
                                        onRectChange = { updated -> currentOnRectChange(updated) },
                                        onReset = {
                                            if (onResetRect != null) {
                                                onResetRect()
                                            } else {
                                                currentOnRectChange(
                                                    LayoutPackStateController.enforceFloaterRect(
                                                        initialClampedRect,
                                                        currentViewport,
                                                    ),
                                                )
                                            }
                                        },
                                        onDismiss = {
                                            geometryPopoverOpen = false
                                            shouldRestoreGeometryTriggerFocus = true
                                        },
                                        shaded = shaded,
                                        headerHeightDp = shadedHeaderHeightDp,
                                    )
                                }
                            }
                            if (!useTrafficLightControls) {
                                FloaterStandardCaptionButtons(
                                    panelId = panelId,
                                    chrome = chrome,
                                    shaded = shaded,
                                    canMinimise = canMinimise,
                                    canClose = canClose,
                                    shadeCd = shadeCd,
                                    shadeStateDescription = shadeStateDescription,
                                    minimiseCd = minimiseCd,
                                    closeCd = closeCd,
                                    onFocus = onFocus,
                                    onToggleShade = onToggleShade,
                                    onMinimise = onMinimise,
                                    onClose = onClose,
                                )
                            }
                        }
                    }
                }
                if (!shaded) {
                    if (isGeometricSteppedChrome) {
                        ArtDecoRuleHeaderDivider(
                            modifier = Modifier.testTag("floater_art_deco_divider_$panelId"),
                            fallbackAccent = artDecoAccentColor,
                            isFocused = isFocused,
                            surfaceBackground = chrome.windowSurface,
                        )
                    } else if (chrome.headerStyle != DesktopHeaderStyle.FLAT &&
                        chrome.headerStyle != DesktopHeaderStyle.RULE &&
                        chrome.headerStyle != DesktopHeaderStyle.EDITORIAL
                    ) {
                        ThemedHorizontalDivider()
                    }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    ) {
                        if (chrome.showElbowBar) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .width((chrome.elbowWidth / 4f).coerceAtLeast(elbowBadgeHorizontalPadding))
                                    .background(chrome.elbowBadge.background)
                                    .testTag("floater_elbow_bar_$panelId"),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .testTag("floater_body_$panelId"),
                        ) {
                            content()
                        }
                    }
                }
            }
        }
        if (!shaded) {
            FloaterPerimeterResizeLayer(
                panelId = panelId,
                chrome = chrome,
                canClose = canClose,
                resizeCd = resizeCd,
                resizeCustomActions = resizeCustomActions,
                activeResizeEdge = activeResizeEdge,
                onActiveResizeEdgeChange = { edge -> activeResizeEdge = edge },
                currentRect = { currentRect },
                currentViewport = { currentViewport },
                currentShaded = { currentShaded },
                currentHeaderHeightDp = { currentShadedHeaderHeightDp },
                onFocus = { currentOnFocus() },
                onRectChange = { updated -> currentOnRectChange(updated) },
                onTransientRectChange = { updated -> (currentOnTransientRectChange ?: currentOnRectChange).invoke(updated) },
                onRectCommit = { currentOnRectCommit?.invoke() },
                onClose = { currentOnClose() },
            )
        }
    }
}

@Composable
private fun BoxScope.FloaterPerimeterResizeLayer(
    panelId: String,
    chrome: ResolvedFloaterChrome,
    canClose: Boolean,
    resizeCd: String,
    resizeCustomActions: List<CustomAccessibilityAction>,
    activeResizeEdge: FloaterResizeEdge?,
    onActiveResizeEdgeChange: (FloaterResizeEdge?) -> Unit,
    currentRect: () -> LpRect,
    currentViewport: () -> LpViewport,
    currentShaded: () -> Boolean,
    currentHeaderHeightDp: () -> Int,
    onFocus: () -> Unit,
    onRectChange: (LpRect) -> Unit,
    onTransientRectChange: (LpRect) -> Unit,
    onRectCommit: () -> Unit,
    onClose: () -> Unit,
) {
    val edgeThickness = FLOATER_RESIZE_EDGE_THICKNESS
    val cornerSize = FLOATER_RESIZE_CORNER_SIZE

    FloaterResizeHandle(
        panelId = panelId,
        edge = FloaterResizeEdge.TOP,
        chrome = chrome,
        canClose = canClose,
        resizeCd = resizeCd,
        resizeCustomActions = resizeCustomActions,
        isResizing = activeResizeEdge == FloaterResizeEdge.TOP,
        onResizingChange = { resizing ->
            onActiveResizeEdgeChange(if (resizing) FloaterResizeEdge.TOP else null)
        },
        currentRect = currentRect,
        currentViewport = currentViewport,
        currentShaded = currentShaded,
        currentHeaderHeightDp = currentHeaderHeightDp,
        onFocus = onFocus,
        onRectChange = onRectChange,
        onTransientRectChange = onTransientRectChange,
        onRectCommit = onRectCommit,
        onClose = onClose,
        modifier = Modifier
            .align(Alignment.TopCenter)
            .fillMaxWidth()
            .padding(horizontal = cornerSize)
            .height(edgeThickness),
    )
    FloaterResizeHandle(
        panelId = panelId,
        edge = FloaterResizeEdge.BOTTOM,
        chrome = chrome,
        canClose = canClose,
        resizeCd = resizeCd,
        resizeCustomActions = resizeCustomActions,
        isResizing = activeResizeEdge == FloaterResizeEdge.BOTTOM,
        onResizingChange = { resizing ->
            onActiveResizeEdgeChange(if (resizing) FloaterResizeEdge.BOTTOM else null)
        },
        currentRect = currentRect,
        currentViewport = currentViewport,
        currentShaded = currentShaded,
        currentHeaderHeightDp = currentHeaderHeightDp,
        onFocus = onFocus,
        onRectChange = onRectChange,
        onTransientRectChange = onTransientRectChange,
        onRectCommit = onRectCommit,
        onClose = onClose,
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .padding(horizontal = cornerSize)
            .height(edgeThickness),
    )
    FloaterResizeHandle(
        panelId = panelId,
        edge = FloaterResizeEdge.LEFT,
        chrome = chrome,
        canClose = canClose,
        resizeCd = resizeCd,
        resizeCustomActions = resizeCustomActions,
        isResizing = activeResizeEdge == FloaterResizeEdge.LEFT,
        onResizingChange = { resizing ->
            onActiveResizeEdgeChange(if (resizing) FloaterResizeEdge.LEFT else null)
        },
        currentRect = currentRect,
        currentViewport = currentViewport,
        currentShaded = currentShaded,
        currentHeaderHeightDp = currentHeaderHeightDp,
        onFocus = onFocus,
        onRectChange = onRectChange,
        onTransientRectChange = onTransientRectChange,
        onRectCommit = onRectCommit,
        onClose = onClose,
        modifier = Modifier
            .align(Alignment.CenterStart)
            .fillMaxHeight()
            .padding(vertical = cornerSize)
            .width(edgeThickness),
    )
    FloaterResizeHandle(
        panelId = panelId,
        edge = FloaterResizeEdge.RIGHT,
        chrome = chrome,
        canClose = canClose,
        resizeCd = resizeCd,
        resizeCustomActions = resizeCustomActions,
        isResizing = activeResizeEdge == FloaterResizeEdge.RIGHT,
        onResizingChange = { resizing ->
            onActiveResizeEdgeChange(if (resizing) FloaterResizeEdge.RIGHT else null)
        },
        currentRect = currentRect,
        currentViewport = currentViewport,
        currentShaded = currentShaded,
        currentHeaderHeightDp = currentHeaderHeightDp,
        onFocus = onFocus,
        onRectChange = onRectChange,
        onTransientRectChange = onTransientRectChange,
        onRectCommit = onRectCommit,
        onClose = onClose,
        modifier = Modifier
            .align(Alignment.CenterEnd)
            .fillMaxHeight()
            .padding(vertical = cornerSize)
            .width(edgeThickness),
    )
    FloaterResizeHandle(
        panelId = panelId,
        edge = FloaterResizeEdge.TOP_LEFT,
        chrome = chrome,
        canClose = canClose,
        resizeCd = resizeCd,
        resizeCustomActions = resizeCustomActions,
        isResizing = activeResizeEdge == FloaterResizeEdge.TOP_LEFT,
        onResizingChange = { resizing ->
            onActiveResizeEdgeChange(if (resizing) FloaterResizeEdge.TOP_LEFT else null)
        },
        currentRect = currentRect,
        currentViewport = currentViewport,
        currentShaded = currentShaded,
        currentHeaderHeightDp = currentHeaderHeightDp,
        onFocus = onFocus,
        onRectChange = onRectChange,
        onTransientRectChange = onTransientRectChange,
        onRectCommit = onRectCommit,
        onClose = onClose,
        modifier = Modifier
            .align(Alignment.TopStart)
            .size(cornerSize),
    )
    FloaterResizeHandle(
        panelId = panelId,
        edge = FloaterResizeEdge.TOP_RIGHT,
        chrome = chrome,
        canClose = canClose,
        resizeCd = resizeCd,
        resizeCustomActions = resizeCustomActions,
        isResizing = activeResizeEdge == FloaterResizeEdge.TOP_RIGHT,
        onResizingChange = { resizing ->
            onActiveResizeEdgeChange(if (resizing) FloaterResizeEdge.TOP_RIGHT else null)
        },
        currentRect = currentRect,
        currentViewport = currentViewport,
        currentShaded = currentShaded,
        currentHeaderHeightDp = currentHeaderHeightDp,
        onFocus = onFocus,
        onRectChange = onRectChange,
        onTransientRectChange = onTransientRectChange,
        onRectCommit = onRectCommit,
        onClose = onClose,
        modifier = Modifier
            .align(Alignment.TopEnd)
            .size(cornerSize),
    )
    FloaterResizeHandle(
        panelId = panelId,
        edge = FloaterResizeEdge.BOTTOM_LEFT,
        chrome = chrome,
        canClose = canClose,
        resizeCd = resizeCd,
        resizeCustomActions = resizeCustomActions,
        isResizing = activeResizeEdge == FloaterResizeEdge.BOTTOM_LEFT,
        onResizingChange = { resizing ->
            onActiveResizeEdgeChange(if (resizing) FloaterResizeEdge.BOTTOM_LEFT else null)
        },
        currentRect = currentRect,
        currentViewport = currentViewport,
        currentShaded = currentShaded,
        currentHeaderHeightDp = currentHeaderHeightDp,
        onFocus = onFocus,
        onRectChange = onRectChange,
        onTransientRectChange = onTransientRectChange,
        onRectCommit = onRectCommit,
        onClose = onClose,
        modifier = Modifier
            .align(Alignment.BottomStart)
            .size(cornerSize),
    )
    FloaterResizeHandle(
        panelId = panelId,
        edge = FloaterResizeEdge.BOTTOM_RIGHT,
        chrome = chrome,
        canClose = canClose,
        resizeCd = resizeCd,
        resizeCustomActions = resizeCustomActions,
        isResizing = activeResizeEdge == FloaterResizeEdge.BOTTOM_RIGHT,
        onResizingChange = { resizing ->
            onActiveResizeEdgeChange(if (resizing) FloaterResizeEdge.BOTTOM_RIGHT else null)
        },
        currentRect = currentRect,
        currentViewport = currentViewport,
        currentShaded = currentShaded,
        currentHeaderHeightDp = currentHeaderHeightDp,
        onFocus = onFocus,
        onRectChange = onRectChange,
        onTransientRectChange = onTransientRectChange,
        onRectCommit = onRectCommit,
        onClose = onClose,
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .size(cornerSize),
    )
}

@Composable
private fun FloaterResizeHandle(
    panelId: String,
    edge: FloaterResizeEdge,
    chrome: ResolvedFloaterChrome,
    canClose: Boolean,
    resizeCd: String,
    resizeCustomActions: List<CustomAccessibilityAction>,
    isResizing: Boolean,
    onResizingChange: (Boolean) -> Unit,
    currentRect: () -> LpRect,
    currentViewport: () -> LpViewport,
    currentShaded: () -> Boolean,
    currentHeaderHeightDp: () -> Int,
    onFocus: () -> Unit,
    onRectChange: (LpRect) -> Unit,
    onTransientRectChange: (LpRect) -> Unit,
    onRectCommit: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val stateTokens = rememberThemedControlStateTokens()
    val interactionSource = remember(panelId, edge) { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPrimaryHandle = edge == FloaterResizeEdge.BOTTOM_RIGHT

    val latestCurrentRect by rememberUpdatedState(currentRect)
    val latestCurrentViewport by rememberUpdatedState(currentViewport)
    val latestOnFocus by rememberUpdatedState(onFocus)
    val latestOnTransientRectChange by rememberUpdatedState(onTransientRectChange)
    val latestOnRectCommit by rememberUpdatedState(onRectCommit)
    val latestOnResizingChange by rememberUpdatedState(onResizingChange)

    Box(
        modifier = modifier
            .hoverable(interactionSource = interactionSource, enabled = true)
            .themedPointerHoverIcon(enabled = true, icon = PointerIcon.Hand)
            .themedInteractiveStateOverlay(
                tokens = stateTokens,
                shape = if (isPrimaryHandle) chrome.actionButtonShape else RectangleShape,
                enabled = true,
                hovered = isHovered,
                dragged = isResizing,
                borderWidth = look.controlBorderWidth,
            )
            .then(
                if (isPrimaryHandle) {
                    Modifier
                        .systemGestureExclusion()
                        .linkpointDpadCapture(
                            shape = chrome.actionButtonShape,
                            onCapturedKeyEvent = { event ->
                                handleFloaterKeyEvent(
                                    event = event,
                                    rect = latestCurrentRect(),
                                    viewport = latestCurrentViewport(),
                                    canClose = canClose,
                                    resizeOnly = true,
                                    isCaptured = true,
                                    shaded = currentShaded(),
                                    headerHeightDp = currentHeaderHeightDp(),
                                    onRectChange = onRectChange,
                                    onClose = onClose,
                                )
                            },
                        )
                        .semantics {
                            contentDescription = resizeCd
                            customActions = resizeCustomActions
                        }
                } else {
                    Modifier
                },
            )
            .pointerInput(panelId, edge) {
                var emittedResizeUpdate = false
                var resizeAccumX = 0f
                var resizeAccumY = 0f
                var runningRect = latestCurrentRect()
                try {
                    detectDragGestures(
                        onDragStart = {
                            latestOnFocus()
                            latestOnResizingChange(true)
                            resizeAccumX = 0f
                            resizeAccumY = 0f
                            runningRect = latestCurrentRect()
                            emittedResizeUpdate = false
                        },
                        onDragEnd = {
                            latestOnResizingChange(false)
                            if (emittedResizeUpdate) {
                                emittedResizeUpdate = false
                                latestOnRectCommit()
                            }
                        },
                        onDragCancel = {
                            latestOnResizingChange(false)
                            if (emittedResizeUpdate) {
                                emittedResizeUpdate = false
                                latestOnRectCommit()
                            }
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            resizeAccumX += with(density) { dragAmount.x.toDp().value }
                            resizeAccumY += with(density) { dragAmount.y.toDp().value }
                            val dx = resizeAccumX.roundToInt()
                            val dy = resizeAccumY.roundToInt()
                            if (dx != 0 || dy != 0) {
                                resizeAccumX -= dx
                                resizeAccumY -= dy
                                val clamped = resizeFloaterRect(
                                    rect = runningRect,
                                    edge = edge,
                                    dxDp = dx,
                                    dyDp = dy,
                                    viewport = latestCurrentViewport(),
                                )
                                runningRect = clamped
                                latestOnTransientRectChange(clamped)
                                emittedResizeUpdate = true
                            }
                        },
                    )
                } finally {
                    latestOnResizingChange(false)
                    if (emittedResizeUpdate) {
                        emittedResizeUpdate = false
                        latestOnRectCommit()
                    }
                }
            }
            .testTag("${edge.testTagPrefix}$panelId"),
        contentAlignment = Alignment.BottomEnd,
    ) {
        if (isPrimaryHandle) {
            Icon(
                imageVector = LinkpointIcons.Layout.DragHandle,
                contentDescription = null,
                tint = cs.onSurfaceVariant,
                modifier = Modifier
                    .padding(2.dp)
                    .size(12.dp),
            )
        }
    }
}

@Composable
private fun FloaterAquaTrafficLightsRow(
    panelId: String,
    chrome: ResolvedFloaterChrome,
    isFocused: Boolean,
    canClose: Boolean,
    canMinimise: Boolean,
    closeCd: String,
    minimiseCd: String,
    shadeCd: String,
    shadeStateDescription: String,
    onClose: () -> Unit,
    onMinimise: () -> Unit,
    onFocus: () -> Unit,
    onToggleShade: () -> Unit,
    showShade: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val visibleCount = (if (canClose) 1 else 0) + (if (canMinimise) 1 else 0) + (if (showShade) 1 else 0)
    var slotIndex = 0

    fun nextOrbPlacement(): Pair<Alignment, PaddingValues> {
        val current = slotIndex++
        return when {
            visibleCount <= 1 -> Alignment.Center to PaddingValues(0.dp)
            current == 0 -> Alignment.CenterEnd to PaddingValues(end = 4.dp)
            current == visibleCount - 1 -> Alignment.CenterStart to PaddingValues(start = 4.dp)
            else -> Alignment.Center to PaddingValues(0.dp)
        }
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.testTag("floater_aqua_traffic_lights_$panelId"),
    ) {
        if (canClose) {
            val (orbAlignment, orbPadding) = nextOrbPlacement()
            MacAquaTrafficLightButton(
                chrome = chrome,
                dotColor = if (isFocused) cs.error else cs.outlineVariant,
                contentDescription = closeCd,
                chromeTestTag = "floater_close_chrome_$panelId",
                sound = UiInteractionSound.DRAWER_CLOSE,
                orbAlignment = orbAlignment,
                orbPadding = orbPadding,
                onClick = onClose,
                modifier = Modifier.testTag("floater_close_$panelId"),
            )
        }
        if (canMinimise) {
            val (orbAlignment, orbPadding) = nextOrbPlacement()
            MacAquaTrafficLightButton(
                chrome = chrome,
                dotColor = if (isFocused) lp.warn else cs.outlineVariant,
                contentDescription = minimiseCd,
                chromeTestTag = "floater_minimise_chrome_$panelId",
                sound = UiInteractionSound.DRAWER_CLOSE,
                orbAlignment = orbAlignment,
                orbPadding = orbPadding,
                onClick = onMinimise,
                modifier = Modifier.testTag("floater_minimise_$panelId"),
            )
        }
        if (showShade) {
            val (orbAlignment, orbPadding) = nextOrbPlacement()
            MacAquaTrafficLightButton(
                chrome = chrome,
                dotColor = if (isFocused) lp.ok else cs.outlineVariant,
                contentDescription = shadeCd,
                stateDescription = shadeStateDescription,
                chromeTestTag = "floater_shade_chrome_$panelId",
                sound = UiInteractionSound.SELECTION_TICK,
                orbAlignment = orbAlignment,
                orbPadding = orbPadding,
                onClick = {
                    onFocus()
                    onToggleShade()
                },
                modifier = Modifier.testTag("floater_shade_$panelId"),
            )
        }
    }
}

@Composable
private fun FloaterStandardCaptionButtons(
    panelId: String,
    chrome: ResolvedFloaterChrome,
    shaded: Boolean,
    canMinimise: Boolean,
    canClose: Boolean,
    shadeCd: String,
    shadeStateDescription: String,
    minimiseCd: String,
    closeCd: String,
    onFocus: () -> Unit,
    onToggleShade: () -> Unit,
    onMinimise: () -> Unit,
    onClose: () -> Unit,
) {
    FloaterCaptionButton(
        chrome = chrome,
        icon = if (shaded) LinkpointIcons.Nav.ChevronDown else LinkpointIcons.Nav.ChevronUp,
        contentDescription = shadeCd,
        stateDescription = shadeStateDescription,
        chromeTestTag = "floater_shade_chrome_$panelId",
        sound = UiInteractionSound.SELECTION_TICK,
        onClick = {
            onFocus()
            onToggleShade()
        },
        modifier = Modifier.testTag("floater_shade_$panelId"),
    )
    if (canMinimise) {
        FloaterCaptionButton(
            chrome = chrome,
            icon = LinkpointIcons.Action.Decrease,
            contentDescription = minimiseCd,
            chromeTestTag = "floater_minimise_chrome_$panelId",
            sound = UiInteractionSound.DRAWER_CLOSE,
            onClick = onMinimise,
            modifier = Modifier.testTag("floater_minimise_$panelId"),
        )
    }
    if (canClose) {
        FloaterCaptionButton(
            chrome = chrome,
            icon = LinkpointIcons.Action.Close,
            contentDescription = closeCd,
            chromeTestTag = "floater_close_chrome_$panelId",
            sound = UiInteractionSound.DRAWER_CLOSE,
            onClick = onClose,
            modifier = Modifier.testTag("floater_close_$panelId"),
        )
    }
}

@Composable
private fun MacAquaTrafficLightButton(
    chrome: ResolvedFloaterChrome,
    dotColor: Color,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    stateDescription: String? = null,
    chromeTestTag: String? = null,
    sound: UiInteractionSound? = UiInteractionSound.BUTTON_TAP,
    orbAlignment: Alignment = Alignment.Center,
    orbPadding: PaddingValues = PaddingValues(0.dp),
) {
    val look = LocalLinkpointLook.current
    val minTouchTarget = look.densityTokens.minTouchTarget

    MacAquaTrafficLightOrbButton(
        dotColor = dotColor,
        rimBackground = chrome.titleBarBackground,
        contentDescription = contentDescription,
        onClick = onClick,
        modifier = modifier,
        minWidth = minTouchTarget,
        minHeight = maxOf(minTouchTarget, chrome.actionButtonSize, chrome.titleBarHeight),
        enforceMinimumInteractiveSize = true,
        stateDescription = stateDescription,
        chromeTestTag = chromeTestTag,
        sound = sound,
        orbAlignment = orbAlignment,
        orbPadding = orbPadding,
    )
}

/**
 * Interactive Mac OS X Aqua circular gel orb button with a `12.dp` gel sphere, WCAG AA chrome
 * contrast rim, keyboard focus ring, and minimum touch target hit box. Shared between
 * [FloaterWindowFrame] traffic-light controls and [DesktopCameraHud] close chrome.
 */
@Composable
internal fun MacAquaTrafficLightOrbButton(
    dotColor: Color,
    rimBackground: Color,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    minWidth: Dp = LocalLinkpointLook.current.densityTokens.minTouchTarget,
    minHeight: Dp = LocalLinkpointLook.current.densityTokens.minTouchTarget,
    enforceMinimumInteractiveSize: Boolean = false,
    stateDescription: String? = null,
    chromeTestTag: String? = null,
    sound: UiInteractionSound? = UiInteractionSound.BUTTON_TAP,
    orbAlignment: Alignment = Alignment.Center,
    orbPadding: PaddingValues = PaddingValues(0.dp),
) {
    val look = LocalLinkpointLook.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val interactionSource = remember { MutableInteractionSource() }
    val rimColor = ColorContrast.ensureMinContrast(
        fg = cs.outline,
        bg = rimBackground,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )

    Box(
        modifier = modifier
            .defaultMinSize(
                minWidth = minWidth,
                minHeight = minHeight,
            )
            .then(
                if (enforceMinimumInteractiveSize) {
                    Modifier.minimumInteractiveComponentSize()
                } else {
                    Modifier
                },
            )
            .semantics {
                this.contentDescription = contentDescription
                if (stateDescription != null) {
                    this.stateDescription = stateDescription
                }
            }
            .linkpointFocusable(
                shape = look.buttonShape,
                interactionSource = interactionSource,
            )
            .audioClickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                sound = sound,
                onClick = onClick,
            ),
        contentAlignment = orbAlignment,
    ) {
        Box(
            modifier = Modifier
                .padding(orbPadding)
                .size(12.dp)
                .clip(look.statusDotShape)
                .macAquaGel(
                    base = dotColor,
                    highlight = lp.specularHighlight,
                    cornerRadius = 6.dp,
                )
                .themedBorder(width = 0.5.dp, color = rimColor, shape = look.statusDotShape)
                .then(
                    if (chromeTestTag != null) {
                        Modifier.testTag(chromeTestTag)
                    } else {
                        Modifier
                    },
                ),
        )
    }
}

@Composable
internal fun FloaterCaptionButton(
    chrome: ResolvedFloaterChrome,
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    stateDescription: String? = null,
    chromeTestTag: String? = null,
    sound: UiInteractionSound? = UiInteractionSound.BUTTON_TAP,
) {
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val stateTokens = rememberThemedControlStateTokens()
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val minTouchTarget = look.densityTokens.minTouchTarget
    val useSharpBevel = chrome.actionButtonUseBevel || chrome.actionButtonStyle == FloaterActionButtonStyle.BEVEL
    val useRoundedBevel = look.surfaceTreatment == SurfaceTreatment.BEVEL && !useSharpBevel
    val buttonBackground = chrome.actionButtonBackground
    val buttonForeground = chrome.actionButtonForeground
    val buttonAlpha = if (enabled) chrome.actionButtonAlpha else stateTokens.disabledAlpha
    val visualBorder = when {
        useSharpBevel -> null

        chrome.actionButtonBorderWidth > 0.dp -> look.borderStroke(
            color = buttonForeground,
            width = chrome.actionButtonBorderWidth,
        )

        else -> null
    }
    val iconSize = if (useSharpBevel) {
        16.dp
    } else {
        14.dp
    }

    Box(
        modifier = modifier
            .defaultMinSize(
                minWidth = minTouchTarget,
                minHeight = maxOf(minTouchTarget, chrome.actionButtonSize, chrome.titleBarHeight),
            )
            .minimumInteractiveComponentSize()
            .then(
                if (stateDescription != null) {
                    Modifier.semantics { this.stateDescription = stateDescription }
                } else {
                    Modifier
                },
            )
            .linkpointFocusable(
                shape = chrome.actionButtonShape,
                interactionSource = interactionSource,
            )
            .audioClickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                sound = sound,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        ThemedSurface(
            role = ThemedSurfaceRole.BADGE,
            shape = chrome.actionButtonShape,
            containerColor = buttonBackground,
            contentColor = buttonForeground,
            border = visualBorder,
            borderColor = null,
            useDefaultBorder = false,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            applySurfaceTreatment = false,
            modifier = Modifier
                .size(chrome.actionButtonSize)
                .alpha(buttonAlpha)
                .then(
                    if (chromeTestTag != null) {
                        Modifier.testTag(chromeTestTag)
                    } else {
                        Modifier
                    },
                ),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        when {
                            useSharpBevel -> if (look.retroControlBevel.enabled) {
                                Modifier.retroBevelChrome(
                                    look = look,
                                    polarity = resolveRetroBevelPolarity(pressed = isPressed),
                                )
                            } else {
                                Modifier.bevel3DFrame(raised = !isPressed, thickness = 1.5.dp)
                            }

                            useRoundedBevel -> Modifier.roundedTactileBevel(
                                cornerRadius = look.desktopAdaptation.windowChrome.controlRadius
                                    .takeIf { it > 0.dp }
                                    ?: layout.cornerSmall,
                                raised = !isPressed,
                                drawRim = visualBorder == null,
                                rimColor = cs.outlineVariant,
                            )

                            else -> Modifier
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = buttonForeground,
                    modifier = Modifier.size(iconSize),
                )
            }
        }
    }
}
