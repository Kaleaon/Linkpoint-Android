package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.DesktopHeaderStyle
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalTonalContainerTier
import app.linkpoint.viewer.theme.ResolvedFloaterChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.resolveTonalSurfaceTier
import app.linkpoint.viewer.ui.components.ArtDecoRuleHeaderDivider
import app.linkpoint.viewer.ui.components.DesktopWindowGeometryPopover
import app.linkpoint.viewer.ui.components.LcarsFloaterElbowRail
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.macAquaPinstripe

internal fun Modifier.floaterHeaderDecoration(
    chrome: ResolvedFloaterChrome,
    look: ResolvedLook,
    isSharpBevel: Boolean,
    isRoundedBevel: Boolean,
    isFrostedChrome: Boolean,
    isMacAquaChrome: Boolean,
    isMacAqua: Boolean,
    titleBarBackground: Color,
    shaded: Boolean,
): Modifier = when {
    isSharpBevel -> this

    isRoundedBevel -> this

    isFrostedChrome ->
        this
            .background(titleBarBackground)
            .drawBehind {
                if (chrome.isPspXmbChrome && !look.highContrast) {
                    drawRect(
                        brush = Brush.linearGradient(
                            colorStops = arrayOf(
                                0f to ColorContrast.WHITE.copy(alpha = 0.18f),
                                0.55f to ColorContrast.WHITE.copy(alpha = 0.04f),
                                1f to ColorContrast.WHITE.copy(alpha = 0.12f),
                            ),
                            start = Offset.Zero,
                            end = Offset(size.width, size.height),
                        ),
                    )
                }
                drawLine(
                    color = chrome.titleBarForeground.copy(alpha = 0.24f),
                    start = Offset(0f, 0.5.dp.toPx()),
                    end = Offset(size.width, 0.5.dp.toPx()),
                    strokeWidth = 1.dp.toPx(),
                )
            }

    chrome.isWinampClassicChrome ->
        this.drawBehind {
            if (!look.highContrast) {
                drawRect(
                    brush = Brush.verticalGradient(
                        colorStops = arrayOf(
                            0f to ColorContrast.WHITE.copy(alpha = 0.10f),
                            1f to ColorContrast.BLACK.copy(alpha = 0.28f),
                        ),
                    ),
                )
            }
            val stroke = 1.dp.toPx()
            drawLine(
                color = chrome.headerSecondaryRuleColor,
                start = Offset(0f, size.height - stroke / 2f),
                end = Offset(size.width, size.height - stroke / 2f),
                strokeWidth = stroke,
            )
        }

    isMacAquaChrome || isMacAqua -> this.macAquaPinstripe(
        base = titleBarBackground,
        stripeColor = chrome.titleBarForeground,
    )

    else -> when (chrome.headerStyle) {
        DesktopHeaderStyle.GLASS -> this.drawBehind {
            drawLine(
                color = chrome.titleBarForeground.copy(alpha = 0.24f),
                start = Offset(0f, 0.5.dp.toPx()),
                end = Offset(size.width, 0.5.dp.toPx()),
                strokeWidth = 1.dp.toPx(),
            )
        }

        DesktopHeaderStyle.RULE -> {
            val ruleStrokeWidth = resolveRuleHeaderStrokeWidth(
                isActive = chrome.isActive,
                highContrast = look.highContrast,
                shaded = shaded,
            )
            if (ruleStrokeWidth > 0.dp) {
                this.drawBehind {
                    val stroke = ruleStrokeWidth.toPx()
                    drawLine(
                        color = chrome.headerAccentRuleColor,
                        start = Offset(0f, size.height - stroke / 2f),
                        end = Offset(size.width, size.height - stroke / 2f),
                        strokeWidth = stroke,
                    )
                }
            } else {
                this
            }
        }

        DesktopHeaderStyle.EDITORIAL -> {
            val ruleGeometry = resolveEditorialHeaderRuleGeometry(
                chrome = chrome,
                shaded = shaded,
                highContrast = look.highContrast,
            )
            if (ruleGeometry != null) {
                this.drawBehind {
                    val primaryStroke = ruleGeometry.primaryStrokeWidth.toPx()
                    val secondaryStroke = ruleGeometry.secondaryStrokeWidth.toPx()
                    val gap = ruleGeometry.gap.toPx()
                    val inset = ruleGeometry.inset.toPx()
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
            } else {
                this
            }
        }

        DesktopHeaderStyle.TERMINAL_BAR -> {
            val ruleStrokeWidth = resolveTerminalBarHeaderRuleStrokeWidth(
                chrome = chrome,
                shaded = shaded,
            )
            if (ruleStrokeWidth > 0.dp) {
                this.drawBehind {
                    val stroke = ruleStrokeWidth.toPx()
                    drawLine(
                        color = chrome.headerAccentRuleColor,
                        start = Offset(0f, size.height - stroke / 2f),
                        end = Offset(size.width, size.height - stroke / 2f),
                        strokeWidth = stroke,
                    )
                }
            } else {
                this
            }
        }

        DesktopHeaderStyle.GEOMETRIC_STEPPED,
        DesktopHeaderStyle.LCARS_ELBOW,
        DesktopHeaderStyle.FLAT,
        DesktopHeaderStyle.STANDARD,
        DesktopHeaderStyle.STARGATE_TACTICAL,
        -> this
    }
}

@Composable
internal fun FloaterTitleBarCaptionActions(
    panelId: String,
    title: String,
    chrome: ResolvedFloaterChrome,
    useCompactOverflow: Boolean,
    useTrafficLightControls: Boolean,
    shaded: Boolean,
    canMinimise: Boolean,
    canClose: Boolean,
    minTouchTarget: Dp,
    moreActionsCd: String,
    geometryCd: String,
    geometryStateDescription: String,
    overflowStateDescription: String,
    shadeCd: String,
    shadeStateDescription: String,
    minimiseCd: String,
    closeCd: String,
    overflowMenuOpen: Boolean,
    onOverflowMenuOpenChange: (Boolean) -> Unit,
    onRestoreOverflowFocusChange: (Boolean) -> Unit,
    overflowTriggerFocusRequester: FocusRequester,
    geometryPopoverOpen: Boolean,
    onGeometryPopoverOpenChange: (Boolean) -> Unit,
    onRestoreGeometryFocus: () -> Unit,
    geometryTriggerFocusRequester: FocusRequester,
    currentRect: LpRect,
    currentViewport: LpViewport,
    shadedHeaderHeightDp: Int,
    onFocus: () -> Unit,
    onCurrentFocus: () -> Unit,
    onRectChange: (LpRect) -> Unit,
    onResetGeometry: () -> Unit,
    onToggleShade: () -> Unit,
    onMinimise: () -> Unit,
    onClose: () -> Unit,
    onPopOutToWindow: (() -> Unit)? = null,
    standardCaptionButtons: @Composable () -> Unit,
) {
    val popOutCd = if (onPopOutToWindow != null) {
        stringResource(R.string.companion_window_pop_out_cd, title)
    } else {
        ""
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
                            onOverflowMenuOpenChange(false)
                            onRestoreOverflowFocusChange(true)
                        } else {
                            onOverflowMenuOpenChange(true)
                        }
                    },
                    modifier = Modifier
                        .focusRequester(overflowTriggerFocusRequester)
                        .testTag("floater_overflow_$panelId"),
                )
                ThemedDropdownMenu(
                    expanded = overflowMenuOpen,
                    onDismissRequest = {
                        onOverflowMenuOpenChange(false)
                        onRestoreOverflowFocusChange(true)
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
                        // ui-audio-quiet: floater menu action delegates audio to caller handler
                        playInteractionSound = false,
                        stateDescription = geometryStateDescription,
                        onClick = {
                            onFocus()
                            onOverflowMenuOpenChange(false)
                            onGeometryPopoverOpenChange(true)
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
                            onOverflowMenuOpenChange(false)
                            onRestoreOverflowFocusChange(true)
                            onToggleShade()
                        },
                        modifier = Modifier
                            .defaultMinSize(minWidth = minTouchTarget, minHeight = minTouchTarget)
                            .testTag("floater_overflow_shade_$panelId"),
                    )
                    if (onPopOutToWindow != null) {
                        ThemedDropdownMenuItem(
                            text = { Text(text = popOutCd) },
                            leadingIcon = {
                                Icon(
                                    imageVector = LinkpointIcons.Layout.BringToFront,
                                    contentDescription = null,
                                )
                            },
                            sound = UiInteractionSound.DRAWER_OPEN,
                            onClick = {
                                onOverflowMenuOpenChange(false)
                                onRestoreOverflowFocusChange(false)
                                onPopOutToWindow()
                            },
                            modifier = Modifier
                                .defaultMinSize(minWidth = minTouchTarget, minHeight = minTouchTarget)
                                .testTag("floater_overflow_pop_out_$panelId"),
                        )
                    }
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
                                onOverflowMenuOpenChange(false)
                                onRestoreOverflowFocusChange(false)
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
                        onFocus = onCurrentFocus,
                        onRectChange = onRectChange,
                        onReset = onResetGeometry,
                        onDismiss = {
                            onGeometryPopoverOpenChange(false)
                            onRestoreGeometryFocus()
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
                            onGeometryPopoverOpenChange(false)
                            onRestoreGeometryFocus()
                        } else {
                            onGeometryPopoverOpenChange(true)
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
                        onFocus = onCurrentFocus,
                        onRectChange = onRectChange,
                        onReset = onResetGeometry,
                        onDismiss = {
                            onGeometryPopoverOpenChange(false)
                            onRestoreGeometryFocus()
                        },
                        shaded = shaded,
                        headerHeightDp = shadedHeaderHeightDp,
                    )
                }
            }
            if (onPopOutToWindow != null) {
                FloaterCaptionButton(
                    chrome = chrome,
                    icon = LinkpointIcons.Layout.BringToFront,
                    contentDescription = popOutCd,
                    chromeTestTag = "floater_pop_out_chrome_$panelId",
                    sound = UiInteractionSound.DRAWER_OPEN,
                    onClick = {
                        onFocus()
                        onPopOutToWindow()
                    },
                    modifier = Modifier.testTag("floater_pop_out_$panelId"),
                )
            }
            if (!useTrafficLightControls) {
                standardCaptionButtons()
            }
        }
    }
}

@Composable
internal fun ColumnScope.FloaterExpandedBodySection(
    panelId: String,
    chrome: ResolvedFloaterChrome,
    look: ResolvedLook,
    cs: ColorScheme,
    isFocused: Boolean,
    isGeometricSteppedChrome: Boolean,
    artDecoAccentColor: Color,
    elbowBadgeHorizontalPadding: Dp,
    clampedRectWidthDp: Int,
    sharpBevelFrameInset: Dp,
    content: @Composable () -> Unit,
) {
    if (isGeometricSteppedChrome) {
        ArtDecoRuleHeaderDivider(
            modifier = Modifier.testTag("floater_art_deco_divider_$panelId"),
            fallbackAccent = artDecoAccentColor,
            isFocused = isFocused,
            surfaceBackground = chrome.windowSurface,
        )
    } else if (chrome.headerStyle == DesktopHeaderStyle.STARGATE_TACTICAL) {
        val stargateRuleGeometry = resolveStargateHeaderRuleGeometry(
            chrome = chrome,
            shaded = false,
            highContrast = look.highContrast,
        )
        if (stargateRuleGeometry != null) {
            StargateTacticalFloaterHeaderDivider(
                panelId = panelId,
                chrome = chrome,
                geometry = stargateRuleGeometry,
                highContrast = look.highContrast,
            )
        }
    } else if (shouldEmitFloaterHeaderDivider(chrome.headerStyle)) {
        ThemedHorizontalDivider(
            modifier = Modifier.testTag("floater_header_divider_$panelId"),
        )
    }
    val elbowSpineWidth = if (chrome.showElbowBar) {
        (chrome.elbowWidth / 4f).coerceAtLeast(elbowBadgeHorizontalPadding)
    } else {
        0.dp
    }
    val elbowInnerRadius = if (chrome.showElbowBar) {
        look.lcars.panelSpineInnerRadius.coerceAtLeast(0.dp)
    } else {
        0.dp
    }
    val elbowBarWidth = if (chrome.showElbowBar) {
        val maxElbowBarWidth = chrome.elbowWidth.coerceAtLeast(elbowSpineWidth)
        (elbowSpineWidth + elbowInnerRadius).coerceAtMost(maxElbowBarWidth)
    } else {
        0.dp
    }
    val floaterBodyWidthDp = (clampedRectWidthDp.dp - sharpBevelFrameInset * 2 - elbowBarWidth)
        .coerceAtLeast(0.dp)
    Row(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth(),
    ) {
        if (chrome.showElbowBar) {
            LcarsFloaterElbowRail(
                color = chrome.elbowBadge.background,
                spineWidth = elbowSpineWidth,
                innerRadius = elbowInnerRadius,
                railWidth = elbowBarWidth,
                modifier = Modifier.testTag("floater_elbow_bar_$panelId"),
            )
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .testTag("floater_body_$panelId"),
        ) {
            CompositionLocalProvider(
                LocalCompactNavBarAvailableWidth provides floaterBodyWidthDp,
                LocalTonalContainerTier provides resolveTonalSurfaceTier(
                    containerColor = chrome.windowSurface,
                    colorScheme = cs,
                    fallback = LocalTonalContainerTier.current,
                ),
            ) {
                content()
            }
        }
    }
}
