package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.PopupProperties
import app.linkpoint.viewer.layout.FloaterGeometryHelpers
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.ui.resolveShellChromeElevation
import app.linkpoint.viewer.uicomponents.R as UiComponentsR
/** Default single-pointer and TalkBack custom-action step size in dp for desktop floaters. */
const val DESKTOP_FLOATER_ACCESSIBLE_STEP_DP: Int = 24

/**
 * Resolves the border for the desktop floater geometry popover from [look].
 * Returns `null` for [SurfaceTreatment.FROSTED] and [SurfaceTreatment.GLOSS] packs when
 * [glassEnabled] is `true` and high contrast is off so [ThemedSurface] renders its specular rim,
 * uses [ResolvedLook.panelBorder] (`null` for borderless [CardStyle.TONAL] packs such as
 * `M3_EXPRESSIVE`), and preserves the explicit `1.dp`-minimum [ResolvedLook.controlBorder] stroke
 * for non-tonal packs or reduced-effects / high-contrast fallbacks.
 */
fun resolveFloaterGeometryPopoverBorder(
    look: ResolvedLook,
    glassEnabled: Boolean = false,
): BorderStroke? = when {
    (look.surfaceTreatment == SurfaceTreatment.FROSTED || look.surfaceTreatment == SurfaceTreatment.GLOSS) &&
        glassEnabled &&
        !look.highContrast -> null

    look.look.card == CardStyle.TONAL -> look.panelBorder

    else -> look.borderStroke(
        color = look.controlBorder,
        width = look.controlBorderWidth.coerceAtLeast(1.dp),
    )
}

/**
 * Pure step adjustment for desktop floating window geometry, clamping the resulting rectangle
 * inside [viewport] via [FloaterGeometryHelpers.enforceFloaterRect] (WCAG 2.2 SC 2.5.7).
 */
fun stepDesktopFloaterRect(
    rect: LpRect,
    viewport: LpViewport,
    deltaXDp: Int = 0,
    deltaYDp: Int = 0,
    deltaWidthDp: Int = 0,
    deltaHeightDp: Int = 0,
    shaded: Boolean = false,
    headerHeightDp: Int = FloaterGeometryHelpers.DEFAULT_SHADED_HEADER_HEIGHT_DP,
): LpRect {
    val next = rect.copy(
        xDp = rect.xDp + deltaXDp,
        yDp = rect.yDp + deltaYDp,
        widthDp = rect.widthDp + deltaWidthDp,
        heightDp = rect.heightDp + deltaHeightDp,
    )
    return FloaterGeometryHelpers.enforceFloaterRect(
        rect = next,
        viewport = viewport,
        shaded = shaded,
        headerHeightDp = headerHeightDp,
    )
}

/**
 * Builds TalkBack / Switch Access directional move [CustomAccessibilityAction] items for a
 * floating window title bar so assistive-technology users can reposition windows directly
 * without opening a popover (WCAG 2.2 SC 2.5.7, SC 4.1.2, Technique G10).
 */
fun buildFloaterMoveCustomActions(
    moveLeftLabel: String,
    moveRightLabel: String,
    moveUpLabel: String,
    moveDownLabel: String,
    stepDp: Int = DESKTOP_FLOATER_ACCESSIBLE_STEP_DP,
    currentRect: () -> LpRect,
    currentViewport: () -> LpViewport,
    currentShaded: () -> Boolean = { false },
    currentHeaderHeightDp: () -> Int = { FloaterGeometryHelpers.DEFAULT_SHADED_HEADER_HEIGHT_DP },
    onFocus: () -> Unit,
    onRectChange: (LpRect) -> Unit,
    performUiAudio: (UiInteractionSound) -> Unit = {},
): List<CustomAccessibilityAction> = listOf(
    audioCustomAccessibilityAction(moveLeftLabel, performUiAudio) {
        onFocus()
        val updated = stepDesktopFloaterRect(
            rect = currentRect(),
            viewport = currentViewport(),
            deltaXDp = -stepDp,
            shaded = currentShaded(),
            headerHeightDp = currentHeaderHeightDp(),
        )
        onRectChange(updated)
        true
    },
    audioCustomAccessibilityAction(moveRightLabel, performUiAudio) {
        onFocus()
        val updated = stepDesktopFloaterRect(
            rect = currentRect(),
            viewport = currentViewport(),
            deltaXDp = stepDp,
            shaded = currentShaded(),
            headerHeightDp = currentHeaderHeightDp(),
        )
        onRectChange(updated)
        true
    },
    audioCustomAccessibilityAction(moveUpLabel, performUiAudio) {
        onFocus()
        val updated = stepDesktopFloaterRect(
            rect = currentRect(),
            viewport = currentViewport(),
            deltaYDp = -stepDp,
            shaded = currentShaded(),
            headerHeightDp = currentHeaderHeightDp(),
        )
        onRectChange(updated)
        true
    },
    audioCustomAccessibilityAction(moveDownLabel, performUiAudio) {
        onFocus()
        val updated = stepDesktopFloaterRect(
            rect = currentRect(),
            viewport = currentViewport(),
            deltaYDp = stepDp,
            shaded = currentShaded(),
            headerHeightDp = currentHeaderHeightDp(),
        )
        onRectChange(updated)
        true
    },
)

/**
 * Builds TalkBack / Switch Access directional resize [CustomAccessibilityAction] items for a
 * floating window resize handle so assistive-technology users can resize windows directly
 * without dragging or opening a popover (WCAG 2.2 SC 2.5.7, SC 4.1.2, Technique G10).
 */
fun buildFloaterResizeCustomActions(
    widerLabel: String,
    narrowerLabel: String,
    tallerLabel: String,
    shorterLabel: String,
    stepDp: Int = DESKTOP_FLOATER_ACCESSIBLE_STEP_DP,
    currentRect: () -> LpRect,
    currentViewport: () -> LpViewport,
    currentShaded: () -> Boolean = { false },
    currentHeaderHeightDp: () -> Int = { FloaterGeometryHelpers.DEFAULT_SHADED_HEADER_HEIGHT_DP },
    onFocus: () -> Unit,
    onRectChange: (LpRect) -> Unit,
    performUiAudio: (UiInteractionSound) -> Unit = {},
): List<CustomAccessibilityAction> = listOf(
    audioCustomAccessibilityAction(widerLabel, performUiAudio) {
        onFocus()
        val updated = stepDesktopFloaterRect(
            rect = currentRect(),
            viewport = currentViewport(),
            deltaWidthDp = stepDp,
            shaded = currentShaded(),
            headerHeightDp = currentHeaderHeightDp(),
        )
        onRectChange(updated)
        true
    },
    audioCustomAccessibilityAction(narrowerLabel, performUiAudio) {
        onFocus()
        val updated = stepDesktopFloaterRect(
            rect = currentRect(),
            viewport = currentViewport(),
            deltaWidthDp = -stepDp,
            shaded = currentShaded(),
            headerHeightDp = currentHeaderHeightDp(),
        )
        onRectChange(updated)
        true
    },
    audioCustomAccessibilityAction(tallerLabel, performUiAudio) {
        onFocus()
        val updated = stepDesktopFloaterRect(
            rect = currentRect(),
            viewport = currentViewport(),
            deltaHeightDp = stepDp,
            shaded = currentShaded(),
            headerHeightDp = currentHeaderHeightDp(),
        )
        onRectChange(updated)
        true
    },
    audioCustomAccessibilityAction(shorterLabel, performUiAudio) {
        onFocus()
        val updated = stepDesktopFloaterRect(
            rect = currentRect(),
            viewport = currentViewport(),
            deltaHeightDp = -stepDp,
            shaded = currentShaded(),
            headerHeightDp = currentHeaderHeightDp(),
        )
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
fun DesktopWindowGeometryPopover(
    panelId: String,
    windowTitle: String,
    rect: LpRect,
    viewport: LpViewport,
    onFocus: () -> Unit,
    onRectChange: (LpRect) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
    stepDp: Int = DESKTOP_FLOATER_ACCESSIBLE_STEP_DP,
    shaded: Boolean = false,
    headerHeightDp: Int = FloaterGeometryHelpers.DEFAULT_SHADED_HEADER_HEIGHT_DP,
) {
    val pack = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val density = LocalDensity.current
    val offsetYPx = with(density) { 48.dp.roundToPx() }
    val popoverFocusRequester = remember(panelId) { FocusRequester() }

    val popoverTitle = stringResource(UiComponentsR.string.desktop_floater_geometry_popover_title, windowTitle)
    val moveSectionLabel = stringResource(UiComponentsR.string.desktop_floater_geometry_section_move)
    val resizeSectionLabel = stringResource(UiComponentsR.string.desktop_floater_geometry_section_resize)
    val moveLeftLabel = viewerStringResource("desktop_floater_move_left_cd", "Move left")
    val moveRightLabel = viewerStringResource("desktop_floater_move_right_cd", "Move right")
    val moveUpLabel = viewerStringResource("desktop_floater_move_up_cd", "Move up")
    val moveDownLabel = viewerStringResource("desktop_floater_move_down_cd", "Move down")
    val widerLabel = viewerStringResource("desktop_floater_resize_wider_cd", "Wider")
    val narrowerLabel = viewerStringResource("desktop_floater_resize_narrower_cd", "Narrower")
    val tallerLabel = viewerStringResource("desktop_floater_resize_taller_cd", "Taller")
    val shorterLabel = viewerStringResource("desktop_floater_resize_shorter_cd", "Shorter")
    val resetLabel = stringResource(UiComponentsR.string.desktop_floater_geometry_reset)
    val doneLabel = stringResource(UiComponentsR.string.desktop_floater_geometry_done)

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
            shaded = shaded,
            headerHeightDp = headerHeightDp,
        )
        onRectChange(updated)
    }

    ThemedPopup(
        alignment = Alignment.TopEnd,
        offset = IntOffset(0, offsetYPx),
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
        autoEmitOpen = true,
        lifecycleKey = panelId,
    ) {
        LaunchedEffect(panelId) {
            val _ = popoverFocusRequester.requestFocusSafely()
        }
        val glassEnabled = LocalGlassEffectsEnabled.current
        val popoverShadowElevation = resolveShellChromeElevation(
            shadowPolicy = look.overlayShadowPolicy,
            cardElevation = look.overlayShadowElevation,
            surfaceTreatment = look.surfaceTreatment,
            glassEnabled = glassEnabled,
        )
        ThemedSurface(
            role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
            shape = look.panelShape,
            containerColor = look.panelSurface,
            border = resolveFloaterGeometryPopoverBorder(look, glassEnabled = glassEnabled),
            useDefaultBorder = false,
            shadowElevation = popoverShadowElevation,
            showTacticalChevronNotches = true,
            modifier = Modifier
                .widthIn(min = 240.dp, max = 320.dp)
                .accessibleOverlayPane(popoverTitle)
                .testTag("floater_geometry_popover_$panelId"),
        ) {
            val cs = MaterialTheme.colorScheme
            val densityTokens = look.densityTokens
            val compactGap = (densityTokens.listSpacing / 2).coerceAtMost(4.dp)
            Column(
                modifier = Modifier.padding(LocalLinkpointDensity.current.cardPadding),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Text(
                    text = if (look.uppercaseLabels) popoverTitle.uppercase() else popoverTitle,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = pack.headerLetterSpacing.sp,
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

                ThemedSectionTitle(
                    title = moveSectionLabel,
                )
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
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
                }

                ThemedSectionTitle(
                    title = resizeSectionLabel,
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
                        onClick = { dismiss() },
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
