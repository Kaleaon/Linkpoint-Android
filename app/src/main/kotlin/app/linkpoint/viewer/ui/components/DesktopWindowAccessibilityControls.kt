package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import app.linkpoint.viewer.R
import app.linkpoint.viewer.layout.LayoutPackStateController
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook

/** Default single-pointer and TalkBack custom-action step size in dp for desktop floaters. */
internal const val DESKTOP_FLOATER_ACCESSIBLE_STEP_DP: Int = 24

/**
 * Pure step adjustment for desktop floating window geometry, clamping the resulting rectangle
 * inside [viewport] via [LayoutPackStateController.enforceFloaterRect] (WCAG 2.2 SC 2.5.7).
 */
internal fun stepDesktopFloaterRect(
    rect: LpRect,
    viewport: LpViewport,
    deltaXDp: Int = 0,
    deltaYDp: Int = 0,
    deltaWidthDp: Int = 0,
    deltaHeightDp: Int = 0,
): LpRect {
    val next = rect.copy(
        xDp = rect.xDp + deltaXDp,
        yDp = rect.yDp + deltaYDp,
        widthDp = rect.widthDp + deltaWidthDp,
        heightDp = rect.heightDp + deltaHeightDp,
    )
    return LayoutPackStateController.enforceFloaterRect(next, viewport)
}

/**
 * Builds TalkBack / Switch Access directional move [CustomAccessibilityAction] items for a
 * floating window title bar so assistive-technology users can reposition windows directly
 * without opening a popover (WCAG 2.2 SC 2.5.7, SC 4.1.2, Technique G10).
 */
internal fun buildFloaterMoveCustomActions(
    moveLeftLabel: String,
    moveRightLabel: String,
    moveUpLabel: String,
    moveDownLabel: String,
    stepDp: Int = DESKTOP_FLOATER_ACCESSIBLE_STEP_DP,
    currentRect: () -> LpRect,
    currentViewport: () -> LpViewport,
    onFocus: () -> Unit,
    onRectChange: (LpRect) -> Unit,
): List<CustomAccessibilityAction> = listOf(
    CustomAccessibilityAction(moveLeftLabel) {
        onFocus()
        val updated = stepDesktopFloaterRect(currentRect(), currentViewport(), deltaXDp = -stepDp)
        onRectChange(updated)
        true
    },
    CustomAccessibilityAction(moveRightLabel) {
        onFocus()
        val updated = stepDesktopFloaterRect(currentRect(), currentViewport(), deltaXDp = stepDp)
        onRectChange(updated)
        true
    },
    CustomAccessibilityAction(moveUpLabel) {
        onFocus()
        val updated = stepDesktopFloaterRect(currentRect(), currentViewport(), deltaYDp = -stepDp)
        onRectChange(updated)
        true
    },
    CustomAccessibilityAction(moveDownLabel) {
        onFocus()
        val updated = stepDesktopFloaterRect(currentRect(), currentViewport(), deltaYDp = stepDp)
        onRectChange(updated)
        true
    },
)

/**
 * Builds TalkBack / Switch Access directional resize [CustomAccessibilityAction] items for a
 * floating window resize handle so assistive-technology users can resize windows directly
 * without dragging or opening a popover (WCAG 2.2 SC 2.5.7, SC 4.1.2, Technique G10).
 */
internal fun buildFloaterResizeCustomActions(
    widerLabel: String,
    narrowerLabel: String,
    tallerLabel: String,
    shorterLabel: String,
    stepDp: Int = DESKTOP_FLOATER_ACCESSIBLE_STEP_DP,
    currentRect: () -> LpRect,
    currentViewport: () -> LpViewport,
    onFocus: () -> Unit,
    onRectChange: (LpRect) -> Unit,
): List<CustomAccessibilityAction> = listOf(
    CustomAccessibilityAction(widerLabel) {
        onFocus()
        val updated = stepDesktopFloaterRect(currentRect(), currentViewport(), deltaWidthDp = stepDp)
        onRectChange(updated)
        true
    },
    CustomAccessibilityAction(narrowerLabel) {
        onFocus()
        val updated = stepDesktopFloaterRect(currentRect(), currentViewport(), deltaWidthDp = -stepDp)
        onRectChange(updated)
        true
    },
    CustomAccessibilityAction(tallerLabel) {
        onFocus()
        val updated = stepDesktopFloaterRect(currentRect(), currentViewport(), deltaHeightDp = stepDp)
        onRectChange(updated)
        true
    },
    CustomAccessibilityAction(shorterLabel) {
        onFocus()
        val updated = stepDesktopFloaterRect(currentRect(), currentViewport(), deltaHeightDp = -stepDp)
        onRectChange(updated)
        true
    },
)

/**
 * Anchored single-pointer geometry popover for desktop floating windows (WCAG 2.2 SC 2.5.7,
 * Technique G219, avoiding Failure F108).
 *
 * Stays open across repeated step adjustments so touch, switch, and pointer users can reposition
 * or resize a window incrementally without reopening the menu, and dismisses on Done, Escape, or
 * outside tap.
 */
@Composable
internal fun DesktopWindowGeometryPopover(
    panelId: String,
    windowTitle: String,
    rect: LpRect,
    viewport: LpViewport,
    onFocus: () -> Unit,
    onRectChange: (LpRect) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
    stepDp: Int = DESKTOP_FLOATER_ACCESSIBLE_STEP_DP,
) {
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val offsetYPx = with(density) { 48.dp.roundToPx() }
    val popoverFocusRequester = remember(panelId) { FocusRequester() }
    val performUiAudio = rememberUiAudioPerformer()
    val currentPerformUiAudio by rememberUpdatedState(performUiAudio)
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    var dismissHandled by remember(panelId) { mutableStateOf(false) }

    fun dismissWithAudio() {
        if (dismissHandled) return
        dismissHandled = true
        currentPerformUiAudio(UiInteractionSound.DRAWER_CLOSE)
        currentOnDismiss()
    }

    val popoverTitle = stringResource(R.string.desktop_floater_geometry_popover_title, windowTitle)
    val moveSectionLabel = stringResource(R.string.desktop_floater_geometry_section_move)
    val resizeSectionLabel = stringResource(R.string.desktop_floater_geometry_section_resize)
    val moveLeftLabel = stringResource(R.string.desktop_floater_move_left_cd)
    val moveRightLabel = stringResource(R.string.desktop_floater_move_right_cd)
    val moveUpLabel = stringResource(R.string.desktop_floater_move_up_cd)
    val moveDownLabel = stringResource(R.string.desktop_floater_move_down_cd)
    val widerLabel = stringResource(R.string.desktop_floater_resize_wider_cd)
    val narrowerLabel = stringResource(R.string.desktop_floater_resize_narrower_cd)
    val tallerLabel = stringResource(R.string.desktop_floater_resize_taller_cd)
    val shorterLabel = stringResource(R.string.desktop_floater_resize_shorter_cd)
    val resetLabel = stringResource(R.string.desktop_floater_geometry_reset)
    val doneLabel = stringResource(R.string.desktop_floater_geometry_done)

    fun applyStep(
        deltaXDp: Int = 0,
        deltaYDp: Int = 0,
        deltaWidthDp: Int = 0,
        deltaHeightDp: Int = 0,
    ) {
        onFocus()
        val updated = stepDesktopFloaterRect(
            rect = rect,
            viewport = viewport,
            deltaXDp = deltaXDp,
            deltaYDp = deltaYDp,
            deltaWidthDp = deltaWidthDp,
            deltaHeightDp = deltaHeightDp,
        )
        onRectChange(updated)
    }

    Popup(
        alignment = Alignment.TopEnd,
        offset = IntOffset(0, offsetYPx),
        onDismissRequest = { dismissWithAudio() },
        properties = PopupProperties(focusable = true),
    ) {
        LaunchedEffect(panelId) {
            popoverFocusRequester.requestFocus()
        }
        ThemedSurface(
            role = ThemedSurfaceRole.PANEL,
            shape = look.panelShape,
            containerColor = look.panelSurface,
            contentColor = cs.onSurface,
            border = LocalLinkpointLook.current.borderStroke(color = look.controlBorder, width = look.controlBorderWidth.coerceAtLeast(1.dp)),
            shadowElevation = look.cardElevation,
            modifier = Modifier
                .widthIn(min = 240.dp, max = 320.dp)
                .accessibleOverlayPane(popoverTitle)
                .onPreviewKeyEvent { keyEvent ->
                    if (keyEvent.type == KeyEventType.KeyDown && keyEvent.key == Key.Escape) {
                        dismissWithAudio()
                        true
                    } else {
                        false
                    }
                }
                .testTag("floater_geometry_popover_$panelId"),
        ) {
            val densityTokens = look.densityTokens
            val compactGap = (densityTokens.listSpacing / 2).coerceAtMost(4.dp)
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Text(
                    text = if (look.uppercaseLabels) popoverTitle.uppercase() else popoverTitle,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .linkpointFocusableHeader(
                            focusRequester = popoverFocusRequester,
                            shape = MaterialTheme.shapes.small,
                        )
                        .testTag("floater_geometry_popover_title_$panelId"),
                )

                Text(
                    text = moveSectionLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                )
                ThemedFlowActionRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.microSpacing,
                    verticalSpacing = LocalLinkpointLook.current.densityTokens.microSpacing,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing, Alignment.CenterHorizontally),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    ThemedIconButton(
                        onClick = { applyStep(deltaXDp = -stepDp) },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .minimumInteractiveComponentSize()
                            .testTag("floater_move_left_$panelId"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Nav.ChevronLeft,
                            contentDescription = moveLeftLabel,
                            tint = cs.onSurface,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    ThemedIconButton(
                        onClick = { applyStep(deltaYDp = -stepDp) },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .minimumInteractiveComponentSize()
                            .testTag("floater_move_up_$panelId"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Nav.ChevronUp,
                            contentDescription = moveUpLabel,
                            tint = cs.onSurface,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    ThemedIconButton(
                        onClick = { applyStep(deltaYDp = stepDp) },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .minimumInteractiveComponentSize()
                            .testTag("floater_move_down_$panelId"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Nav.ChevronDown,
                            contentDescription = moveDownLabel,
                            tint = cs.onSurface,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    ThemedIconButton(
                        onClick = { applyStep(deltaXDp = stepDp) },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .minimumInteractiveComponentSize()
                            .testTag("floater_move_right_$panelId"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Nav.ChevronRight,
                            contentDescription = moveRightLabel,
                            tint = cs.onSurface,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                Text(
                    text = resizeSectionLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                )
                ThemedFlowActionRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.microSpacing,
                    verticalSpacing = LocalLinkpointLook.current.densityTokens.microSpacing,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing, Alignment.CenterHorizontally),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    ThemedIconButton(
                        onClick = { applyStep(deltaWidthDp = -stepDp) },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .minimumInteractiveComponentSize()
                            .testTag("floater_resize_narrower_$panelId"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Decrease,
                            contentDescription = narrowerLabel,
                            tint = cs.onSurface,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    ThemedIconButton(
                        onClick = { applyStep(deltaWidthDp = stepDp) },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .minimumInteractiveComponentSize()
                            .testTag("floater_resize_wider_$panelId"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Add,
                            contentDescription = widerLabel,
                            tint = cs.onSurface,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    ThemedIconButton(
                        onClick = { applyStep(deltaHeightDp = -stepDp) },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .minimumInteractiveComponentSize()
                            .testTag("floater_resize_shorter_$panelId"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Nav.ChevronUp,
                            contentDescription = shorterLabel,
                            tint = cs.onSurface,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    ThemedIconButton(
                        onClick = { applyStep(deltaHeightDp = stepDp) },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .minimumInteractiveComponentSize()
                            .testTag("floater_resize_taller_$panelId"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Nav.ChevronDown,
                            contentDescription = tallerLabel,
                            tint = cs.onSurface,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                ThemedHorizontalDivider()

                ThemedFlowActionRow(
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
                    verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    ThemedButton(
                        onClick = {
                            onFocus()
                            onReset()
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .minimumInteractiveComponentSize()
                            .testTag("floater_geometry_reset_$panelId"),
                    ) {
                        Text(text = resetLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    ThemedButton(
                        onClick = { dismissWithAudio() },
                        variant = ThemedButtonVariant.PRIMARY,
                        playInteractionSound = false,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .minimumInteractiveComponentSize()
                            .testTag("floater_geometry_done_$panelId"),
                    ) {
                        Text(text = doneLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
