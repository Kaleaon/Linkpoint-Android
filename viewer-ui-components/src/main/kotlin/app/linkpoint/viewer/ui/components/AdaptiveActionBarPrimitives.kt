package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.ScreenHeaderBevelStyle
import app.linkpoint.viewer.theme.ScreenHeaderStyle
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.effectiveFontScale
import app.linkpoint.viewer.ui.LARGE_FONT_COLLAPSE_SCALE_THRESHOLD
import app.linkpoint.viewer.ui.shouldStackCardActionRows

/**
 * Shared breakpoints and sizing guarantees for adaptive action bars, composers, card actions,
 * and coordinate input groups across compact phones and large accessibility font scales.
 */
object AdaptiveActionBarDefaults {
    val COMPACT_WIDTH_THRESHOLD: Dp = 400.dp
    const val COMPACT_FONT_SCALE_THRESHOLD: Float = 1.3f
    val MIN_TOUCH_TARGET: Dp = 48.dp
    val MIN_COMPOSER_INPUT_WIDTH: Dp = 160.dp
    val TRANSACTIONS_METRICS_FOUR_COLUMN_MIN_WIDTH: Dp = 600.dp
}

/**
 * Pure compact-space predicate shared by all adaptive action bar primitives.
 * Returns `true` when available horizontal space is below [compactWidthThreshold] (`400.dp`)
 * or when accessibility [fontScale] is at or above [compactFontScaleThreshold] (`1.3f`).
 */
fun isCompactActionBarSpace(
    maxWidth: Dp,
    fontScale: Float,
    compactWidthThreshold: Dp = AdaptiveActionBarDefaults.COMPACT_WIDTH_THRESHOLD,
    compactFontScaleThreshold: Float = AdaptiveActionBarDefaults.COMPACT_FONT_SCALE_THRESHOLD,
    largeTypeEnabled: Boolean = false,
): Boolean = maxWidth < compactWidthThreshold ||
    effectiveFontScale(fontScale, largeTypeEnabled) >= compactFontScaleThreshold

/**
 * Pure breakpoint predicate for 4-column metric strips such as `TransactionsHeroCard`.
 * Requires at least `600.dp` width and standard font scale (`< 1.3f`) before expanding from 2x2.
 */
fun shouldUseFourColumnMetricStrip(
    maxWidth: Dp,
    fontScale: Float,
    minWidth: Dp = AdaptiveActionBarDefaults.TRANSACTIONS_METRICS_FOUR_COLUMN_MIN_WIDTH,
    maxFontScaleExclusive: Float = AdaptiveActionBarDefaults.COMPACT_FONT_SCALE_THRESHOLD,
    largeTypeEnabled: Boolean = false,
): Boolean = maxWidth >= minWidth &&
    effectiveFontScale(fontScale, largeTypeEnabled) < maxFontScaleExclusive

/**
 * Action entry that renders inline on wide viewports and collapses into a [ThemedDropdownMenuItem]
 * inside a [ThemedDropdownMenu] when compact, preserving localized labels, accessibility
 * semantics, audio opt-out flags, and UI test tags.
 */
data class AdaptiveActionItem(
    val label: String,
    val onClick: () -> Unit,
    val icon: ImageVector? = null,
    val enabled: Boolean = true,
    val destructive: Boolean = false,
    val selected: Boolean? = null,
    val stateDescription: String? = null,
    val iconTint: Color? = null,
    val playInteractionSound: Boolean = true,
    val testTag: String? = null,
    val overflowTestTag: String? = null,
    val inlineContent: (@Composable () -> Unit)? = null,
)

/**
 * Card button entry used by [AdaptiveCardActionBar] to render styled [ThemedButton] controls
 * inline or collapse secondary buttons into a [ThemedDropdownMenu] / stacked rows when compact.
 */
data class AdaptiveCardButtonAction(
    val label: String,
    val onClick: () -> Unit,
    val icon: ImageVector? = null,
    val enabled: Boolean = true,
    val destructive: Boolean = false,
    val variant: ThemedButtonVariant = ThemedButtonVariant.PRIMARY,
    val border: BorderStroke? = null,
    val colors: ButtonColors? = null,
    val contentPadding: PaddingValues? = null,
    val stateDescription: String? = null,
    val testTag: String? = null,
    val overflowTestTag: String? = null,
    val playInteractionSound: Boolean = true,
    val selected: Boolean = false,
    val modifier: Modifier = Modifier,
    val weight: Float? = 1f,
    val customContent: (@Composable RowScope.() -> Unit)? = null,
)

/**
 * Compact layout strategy for [AdaptiveCardActionBar].
 */
enum class AdaptiveCardActionStrategy {
    /** Keeps the first action inline and collapses remaining actions into a 48dp overflow menu. */
    OVERFLOW_SECONDARY,

    /** Keeps actions directly clickable by stacking or wrapping buttons onto full-width rows. */
    STACKED_ROWS,
}

@Composable
private fun AdaptiveInlineActionButton(action: AdaptiveActionItem) {
    val customInline = action.inlineContent
    if (customInline != null) {
        customInline()
        return
    }
    val cs = MaterialTheme.colorScheme
    val stateTokens = rememberThemedControlStateTokens()
    val explicitTint = action.iconTint ?: when {
        !action.enabled -> if (action.destructive) {
            stateTokens.destructiveDisabledContentColor
        } else {
            null
        }

        action.destructive -> cs.error

        else -> null
    }
    ThemedIconButton(
        onClick = action.onClick,
        enabled = action.enabled,
        checked = action.selected,
        playInteractionSound = action.playInteractionSound,
        modifier = Modifier
            .defaultMinSize(
                minWidth = AdaptiveActionBarDefaults.MIN_TOUCH_TARGET,
                minHeight = AdaptiveActionBarDefaults.MIN_TOUCH_TARGET,
            )
            .minimumInteractiveComponentSize()
            .then(
                if (action.stateDescription != null) {
                    Modifier.semantics { stateDescription = action.stateDescription }
                } else {
                    Modifier
                },
            )
            .then(if (action.testTag != null) Modifier.testTag(action.testTag) else Modifier),
    ) {
        if (action.icon != null) {
            Icon(
                imageVector = action.icon,
                contentDescription = action.label,
                tint = explicitTint ?: LocalContentColor.current,
            )
        } else {
            Text(
                text = action.label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AdaptiveOverflowMenuItem(
    action: AdaptiveActionItem,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val stateTokens = rememberThemedControlStateTokens()
    val fg = when {
        !action.enabled -> if (action.destructive) {
            stateTokens.destructiveDisabledContentColor
        } else {
            stateTokens.dropdownDisabledContentColor
        }

        action.destructive -> cs.error

        else -> cs.onSurface
    }
    val iconFg = action.iconTint ?: when {
        !action.enabled -> if (action.destructive) {
            stateTokens.destructiveDisabledContentColor
        } else {
            stateTokens.dropdownDisabledContentColor
        }

        action.destructive -> cs.error

        action.selected == true -> cs.primary

        else -> cs.onSurfaceVariant
    }
    val resolvedTag = action.overflowTestTag ?: action.testTag
    ThemedDropdownMenuItem(
        text = {
            Text(
                text = action.label,
                color = fg,
            )
        },
        leadingIcon = action.icon?.let { vec ->
            {
                Icon(
                    imageVector = vec,
                    contentDescription = null,
                    tint = iconFg,
                )
            }
        },
        trailingIcon = if (action.selected == true) {
            {
                Icon(
                    imageVector = LinkpointIcons.Status.Confirm,
                    contentDescription = null,
                    tint = cs.primary,
                )
            }
        } else {
            null
        },
        enabled = action.enabled,
        selected = action.selected,
        stateDescription = action.stateDescription,
        playInteractionSound = action.playInteractionSound,
        onClick = {
            onDismiss()
            action.onClick()
        },
        modifier = Modifier
            .defaultMinSize(minHeight = AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
            .then(if (resolvedTag != null) Modifier.testTag(resolvedTag) else Modifier),
    )
}

/**
 * Shared adaptive header action bar that keeps [leadingAction] (Back/Close), a weighted [title],
 * one [primaryAction], and optional [trailingPinnedAction] inline on a single row while collapsing
 * [secondaryActions] into a [ThemedDropdownMenu] overflow menu when space is compact.
 */
@Composable
fun AdaptiveHeaderActionBar(
    title: @Composable RowScope.() -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    horizontalSpacing: Dp = 2.dp,
    compactWidthThreshold: Dp = AdaptiveActionBarDefaults.COMPACT_WIDTH_THRESHOLD,
    leadingAction: (@Composable () -> Unit)? = null,
    primaryAction: AdaptiveActionItem? = null,
    compactPrimaryActionContent: (@Composable () -> Unit)? = null,
    secondaryActions: List<AdaptiveActionItem> = emptyList(),
    trailingPinnedAction: (@Composable () -> Unit)? = null,
    overflowExpanded: Boolean? = null,
    onOverflowExpandedChange: ((Boolean) -> Unit)? = null,
    overflowContentDescription: String = viewerStringResource(ViewerHostStringKey.TAB_MORE),
    overflowButtonTestTag: String? = null,
    overflowMenuTestTag: String? = null,
    alwaysOverflowActions: (@Composable ColumnScope.(dismiss: () -> Unit) -> Unit)? = null,
    applyHeaderChrome: Boolean = false,
    headerStyleOverride: ScreenHeaderStyle? = null,
    showHeaderContainerBackground: Boolean = applyHeaderChrome,
    showHeaderDivider: Boolean = applyHeaderChrome,
    showHeaderDecorators: Boolean = applyHeaderChrome,
    dividerTestTag: String? = null,
    editorialDividerTestTag: String? = null,
) {
    var internalExpanded by remember { mutableStateOf(false) }
    val expanded = overflowExpanded ?: internalExpanded
    val setExpanded: (Boolean) -> Unit = onOverflowExpandedChange ?: { internalExpanded = it }

    val look = LocalLinkpointLook.current
    val resolvedHeaderStyle = if (applyHeaderChrome || headerStyleOverride != null) {
        headerStyleOverride ?: LookResolver.resolveScreenHeaderStyle(
            layout = LocalLinkpointLayout.current,
            colorScheme = MaterialTheme.colorScheme,
            typography = MaterialTheme.typography,
            accentColor = MaterialTheme.colorScheme.primary,
            extra = LocalLinkpoint.current,
            highContrast = look.highContrast,
        )
    } else {
        null
    }

    val containerModifier = modifier
        .fillMaxWidth()
        .then(
            if (resolvedHeaderStyle != null && showHeaderContainerBackground) {
                Modifier.background(resolvedHeaderStyle.containerColor)
            } else {
                Modifier
            },
        )
        .then(
            when {
                resolvedHeaderStyle != null &&
                    showHeaderDecorators &&
                    (
                        resolvedHeaderStyle.bevelStyle == ScreenHeaderBevelStyle.SHARP_RETRO ||
                            resolvedHeaderStyle.useRaisedBevel
                        ) ->
                    Modifier.retroBevelChrome(look = look, polarity = RetroBevelPolarity.RAISED)

                resolvedHeaderStyle != null &&
                    showHeaderContainerBackground &&
                    showHeaderDecorators &&
                    resolvedHeaderStyle.bevelStyle == ScreenHeaderBevelStyle.ROUNDED_TACTILE &&
                    !look.highContrast ->
                    Modifier.roundedTactileBevel(
                        cornerRadius = 0.dp,
                        bottomCornerRadius = 0.dp,
                        raised = true,
                        drawRim = false,
                        omitBottomEdgeWhenFlat = true,
                    )

                else -> Modifier
            },
        )

    BoxWithConstraints(modifier = containerModifier) {
        val isCompact = isCompactActionBarSpace(
            maxWidth = maxWidth,
            fontScale = currentEffectiveFontScale(),
            compactWidthThreshold = compactWidthThreshold,
        )
        val collapsedSecondary = if (isCompact) secondaryActions else emptyList()
        val inlineSecondary = if (isCompact) emptyList() else secondaryActions
        val showOverflowTrigger = collapsedSecondary.isNotEmpty() || alwaysOverflowActions != null

        val renderActionRow: @Composable () -> Unit = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(contentPadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(horizontalSpacing),
            ) {
                leadingAction?.invoke()
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    content = title,
                )
                if (primaryAction != null) {
                    if (isCompact && compactPrimaryActionContent != null) {
                        compactPrimaryActionContent()
                    } else {
                        AdaptiveInlineActionButton(primaryAction)
                    }
                }
                for (action in inlineSecondary) {
                    AdaptiveInlineActionButton(action)
                }
                if (showOverflowTrigger) {
                    Box {
                        ThemedIconButton(
                            onClick = { setExpanded(true) },
                            modifier = Modifier
                                .defaultMinSize(
                                    minWidth = AdaptiveActionBarDefaults.MIN_TOUCH_TARGET,
                                    minHeight = AdaptiveActionBarDefaults.MIN_TOUCH_TARGET,
                                )
                                .minimumInteractiveComponentSize()
                                .then(
                                    if (overflowButtonTestTag != null) {
                                        Modifier.testTag(overflowButtonTestTag)
                                    } else {
                                        Modifier
                                    },
                                ),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.MoreVertical,
                                contentDescription = overflowContentDescription,
                            )
                        }
                        ThemedDropdownMenu(
                            expanded = expanded,
                            onDismissRequest = { setExpanded(false) },
                            modifier = if (overflowMenuTestTag != null) {
                                Modifier.testTag(overflowMenuTestTag)
                            } else {
                                Modifier
                            },
                        ) {
                            for (action in collapsedSecondary) {
                                AdaptiveOverflowMenuItem(
                                    action = action,
                                    onDismiss = { setExpanded(false) },
                                )
                            }
                            alwaysOverflowActions?.invoke(this) { setExpanded(false) }
                        }
                    }
                }
                trailingPinnedAction?.invoke()
            }
        }

        if (resolvedHeaderStyle != null) {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (showHeaderDecorators && resolvedHeaderStyle.showTopRule) {
                    ThemedScreenHeaderTopRule(style = resolvedHeaderStyle)
                }
                if (showHeaderContainerBackground) {
                    CompositionLocalProvider(LocalContentColor provides resolvedHeaderStyle.contentColor) {
                        renderActionRow()
                    }
                } else {
                    renderActionRow()
                }
                if (showHeaderDivider) {
                    ThemedScreenHeaderDivider(
                        style = resolvedHeaderStyle,
                        dividerTestTag = dividerTestTag,
                        editorialDividerTestTag = editorialDividerTestTag,
                    )
                }
            }
        } else {
            renderActionRow()
        }
    }
}

/**
 * Shared adaptive composer / input bar that guarantees the primary text field retains at least
 * `160.dp` width beside [primarySubmit] on compact phones and large font scales by collapsing
 * optional leading controls and secondary utility icons into a 48dp [ThemedDropdownMenu] trigger.
 */
@Composable
fun AdaptiveComposerInputBar(
    input: @Composable RowScope.(isCompact: Boolean) -> Unit,
    primarySubmit: @Composable (isCompact: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    horizontalSpacing: Dp = LocalLinkpointLook.current.densityTokens.listSpacing.coerceAtMost(6.dp),
    compactWidthThreshold: Dp = AdaptiveActionBarDefaults.COMPACT_WIDTH_THRESHOLD,
    leadingContent: (@Composable () -> Unit)? = null,
    leadingOverflowActions: List<AdaptiveActionItem> = emptyList(),
    secondaryActions: List<AdaptiveActionItem> = emptyList(),
    leadingSecondaryActions: Boolean = false,
    overflowContentDescription: String = viewerStringResource(ViewerHostStringKey.TAB_MORE),
    overflowButtonTestTag: String? = null,
    overflowMenuTestTag: String? = null,
) {
    var overflowExpanded by remember { mutableStateOf(false) }

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val isCompact = isCompactActionBarSpace(
            maxWidth = maxWidth,
            fontScale = currentEffectiveFontScale(),
            compactWidthThreshold = compactWidthThreshold,
        )
        val collapsedActions = if (isCompact) {
            leadingOverflowActions + secondaryActions
        } else {
            emptyList()
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(contentPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(horizontalSpacing),
        ) {
            if (!isCompact) {
                leadingContent?.invoke()
                if (leadingSecondaryActions) {
                    for (action in secondaryActions) {
                        AdaptiveInlineActionButton(action)
                    }
                }
            } else if (collapsedActions.isNotEmpty() && leadingSecondaryActions) {
                AdaptiveOverflowTriggerBox(
                    actions = collapsedActions,
                    expanded = overflowExpanded,
                    onExpandedChange = { overflowExpanded = it },
                    contentDescription = overflowContentDescription,
                    buttonTestTag = overflowButtonTestTag,
                    menuTestTag = overflowMenuTestTag,
                )
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .widthIn(min = AdaptiveActionBarDefaults.MIN_COMPOSER_INPUT_WIDTH),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                input(isCompact)
            }

            if (!isCompact && !leadingSecondaryActions) {
                for (action in secondaryActions) {
                    AdaptiveInlineActionButton(action)
                }
            } else if (isCompact && collapsedActions.isNotEmpty() && !leadingSecondaryActions) {
                AdaptiveOverflowTriggerBox(
                    actions = collapsedActions,
                    expanded = overflowExpanded,
                    onExpandedChange = { overflowExpanded = it },
                    contentDescription = overflowContentDescription,
                    buttonTestTag = overflowButtonTestTag,
                    menuTestTag = overflowMenuTestTag,
                )
            }

            primarySubmit(isCompact)
        }
    }
}

@Composable
private fun AdaptiveOverflowTriggerBox(
    actions: List<AdaptiveActionItem>,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    contentDescription: String,
    buttonTestTag: String?,
    menuTestTag: String?,
) {
    Box {
        ThemedIconButton(
            onClick = { onExpandedChange(true) },
            modifier = Modifier
                .defaultMinSize(
                    minWidth = AdaptiveActionBarDefaults.MIN_TOUCH_TARGET,
                    minHeight = AdaptiveActionBarDefaults.MIN_TOUCH_TARGET,
                )
                .minimumInteractiveComponentSize()
                .then(if (buttonTestTag != null) Modifier.testTag(buttonTestTag) else Modifier),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.MoreVertical,
                contentDescription = contentDescription,
            )
        }
        ThemedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { onExpandedChange(false) },
            modifier = if (menuTestTag != null) Modifier.testTag(menuTestTag) else Modifier,
        ) {
            for (action in actions) {
                AdaptiveOverflowMenuItem(
                    action = action,
                    onDismiss = { onExpandedChange(false) },
                )
            }
        }
    }
}

/**
 * Shared adaptive card button bar that renders [actions] in a single equal-weight [Row] on wide
 * viewports and switches to either a single-row primary + overflow menu
 * ([AdaptiveCardActionStrategy.OVERFLOW_SECONDARY]) or stacked full-width rows with ellipsized
 * single-line labels ([AdaptiveCardActionStrategy.STACKED_ROWS]) when compact.
 */
@Composable
fun AdaptiveCardActionBar(
    actions: List<AdaptiveCardButtonAction>,
    modifier: Modifier = Modifier,
    strategy: AdaptiveCardActionStrategy = AdaptiveCardActionStrategy.OVERFLOW_SECONDARY,
    horizontalSpacing: Dp = LocalLinkpointLook.current.densityTokens.listSpacing.coerceAtMost(6.dp),
    verticalSpacing: Dp = LocalLinkpointLook.current.densityTokens.listSpacing.coerceAtMost(6.dp),
    compactWidthThreshold: Dp = AdaptiveActionBarDefaults.COMPACT_WIDTH_THRESHOLD,
    overflowContentDescription: String = viewerStringResource(ViewerHostStringKey.TAB_MORE),
    overflowButtonTestTag: String? = null,
    overflowMenuTestTag: String? = null,
) {
    if (actions.isEmpty()) return
    var overflowExpanded by remember { mutableStateOf(false) }

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val fontScale = currentEffectiveFontScale()
        val isCompact = isCompactActionBarSpace(
            maxWidth = maxWidth,
            fontScale = fontScale,
            compactWidthThreshold = compactWidthThreshold,
        )

        if (!isCompact) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(horizontalSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (action in actions) {
                    AdaptiveCardButton(
                        action = action,
                        modifier = action.weight?.let { Modifier.weight(it) } ?: Modifier,
                    )
                }
            }
        } else if (strategy == AdaptiveCardActionStrategy.OVERFLOW_SECONDARY && actions.size > 1) {
            val primary = actions.first()
            val overflowItems = actions.drop(1).map { btn ->
                AdaptiveActionItem(
                    label = btn.label,
                    onClick = btn.onClick,
                    icon = btn.icon,
                    enabled = btn.enabled,
                    destructive = btn.destructive,
                    stateDescription = btn.stateDescription,
                    playInteractionSound = btn.playInteractionSound,
                    testTag = btn.testTag,
                    overflowTestTag = btn.overflowTestTag,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(horizontalSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AdaptiveCardButton(
                    action = primary,
                    modifier = Modifier.weight(1f),
                )
                AdaptiveOverflowTriggerBox(
                    actions = overflowItems,
                    expanded = overflowExpanded,
                    onExpandedChange = { overflowExpanded = it },
                    contentDescription = overflowContentDescription,
                    buttonTestTag = overflowButtonTestTag,
                    menuTestTag = overflowMenuTestTag,
                )
            }
        } else {
            // STACKED_ROWS: at large font scales or narrow card widths (< 300.dp) stack every button
            // full-width so action labels never crush; otherwise pair the first two actions on row 1
            // and place any 3rd+ action on a clean second row.
            if (
                shouldStackCardActionRows(
                    containerWidth = maxWidth,
                    effectiveFontScale = fontScale,
                    collapseFontScale = AdaptiveActionBarDefaults.COMPACT_FONT_SCALE_THRESHOLD,
                ) ||
                actions.size <= 1
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(verticalSpacing),
                ) {
                    for (action in actions) {
                        AdaptiveCardButton(
                            action = action,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(verticalSpacing),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(horizontalSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        for (action in actions.take(2)) {
                            AdaptiveCardButton(
                                action = action,
                                modifier = action.weight?.let { Modifier.weight(it) } ?: Modifier,
                            )
                        }
                    }
                    for (extraAction in actions.drop(2)) {
                        AdaptiveCardButton(
                            action = extraAction,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AdaptiveCardButton(
    action: AdaptiveCardButtonAction,
    modifier: Modifier = Modifier,
) {
    val buttonModifier = modifier
        .defaultMinSize(minHeight = AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
        .then(action.modifier)
        .then(if (action.testTag != null) Modifier.testTag(action.testTag) else Modifier)
    val content: @Composable RowScope.() -> Unit = action.customContent ?: {
        if (action.icon != null) {
            Icon(
                imageVector = action.icon,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
        }
        Text(
            text = action.label,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (action.contentPadding != null) {
        ThemedButton(
            onClick = action.onClick,
            enabled = action.enabled,
            variant = action.variant,
            selected = action.selected,
            border = action.border,
            colors = action.colors,
            contentPadding = action.contentPadding,
            stateDescription = action.stateDescription,
            playInteractionSound = action.playInteractionSound,
            modifier = buttonModifier,
            content = content,
        )
    } else {
        ThemedButton(
            onClick = action.onClick,
            enabled = action.enabled,
            variant = action.variant,
            selected = action.selected,
            border = action.border,
            colors = action.colors,
            stateDescription = action.stateDescription,
            playInteractionSound = action.playInteractionSound,
            modifier = buttonModifier,
            content = content,
        )
    }
}

/**
 * Shared adaptive card/list row pairing a primary [content] slot with trailing [actions].
 * Renders inline in a single [Row] on wide viewports and stacks [content] above a wrapping
 * [ThemedFlowActionRow] when compact so titles keep full width and 48dp buttons never clip.
 */
@Composable
fun AdaptiveContentActionRow(
    content: @Composable RowScope.() -> Unit,
    actions: @Composable FlowRowScope.() -> Unit,
    modifier: Modifier = Modifier,
    actionsModifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    horizontalSpacing: Dp = LocalLinkpointLook.current.densityTokens.listSpacing,
    verticalSpacing: Dp = (LocalLinkpointLook.current.densityTokens.listSpacing / 2).coerceAtLeast(4.dp),
    compactActionArrangement: Arrangement.Horizontal = Arrangement.spacedBy(horizontalSpacing),
    compactWidthThreshold: Dp = AdaptiveActionBarDefaults.COMPACT_WIDTH_THRESHOLD,
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val isCompact = isCompactActionBarSpace(
            maxWidth = maxWidth,
            fontScale = currentEffectiveFontScale(),
            compactWidthThreshold = compactWidthThreshold,
        )
        if (!isCompact) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(contentPadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(horizontalSpacing),
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    content = content,
                )
                ThemedFlowActionRow(
                    modifier = actionsModifier,
                    fillMaxWidth = false,
                    horizontalSpacing = horizontalSpacing,
                    verticalSpacing = verticalSpacing,
                    itemVerticalAlignment = Alignment.CenterVertically,
                    content = actions,
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(contentPadding),
                verticalArrangement = Arrangement.spacedBy(verticalSpacing),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    content = content,
                )
                ThemedFlowActionRow(
                    modifier = actionsModifier,
                    fillMaxWidth = true,
                    horizontalSpacing = horizontalSpacing,
                    verticalSpacing = verticalSpacing,
                    horizontalArrangement = compactActionArrangement,
                    itemVerticalAlignment = Alignment.CenterVertically,
                    content = actions,
                )
            }
        }
    }
}

/**
 * Shared movable row-to-column reflow primitive for two child slots. Wraps [primaryContent] and
 * [secondaryContent] in [movableContentOf] backed by [rememberUpdatedState] and focus preservation
 * so active text fields, scroll states, and local state survive responsive width or font-scale
 * transitions across [Row] and [Column] branches without disposing children.
 */
@Composable
fun MovableReflowRowOrColumn(
    useRow: Boolean,
    primaryContent: @Composable (Modifier) -> Unit,
    secondaryContent: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
    horizontalSpacing: Dp = LocalLinkpointLook.current.densityTokens.listSpacing,
    verticalSpacing: Dp = LocalLinkpointLook.current.densityTokens.compactSpacing,
    rowVerticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
    columnHorizontalAlignment: Alignment.Horizontal = Alignment.Start,
    primaryRowModifier: RowScope.() -> Modifier = { Modifier.weight(1f) },
    secondaryRowModifier: RowScope.() -> Modifier = { Modifier },
    primaryColumnModifier: ColumnScope.() -> Modifier = { Modifier.fillMaxWidth() },
    secondaryColumnModifier: ColumnScope.() -> Modifier = { Modifier.fillMaxWidth() },
) {
    val currentPrimary = rememberUpdatedState(primaryContent)
    val currentSecondary = rememberUpdatedState(secondaryContent)
    val primaryFocusController = rememberMovableFocusController(useRow)
    val secondaryFocusController = rememberMovableFocusController(useRow)
    val currentPrimaryFocusController = rememberUpdatedState(primaryFocusController)
    val currentSecondaryFocusController = rememberUpdatedState(secondaryFocusController)
    val movablePrimary = remember {
        movableContentOf<Modifier> { slotModifier ->
            currentPrimary.value(slotModifier.movableFocusPreserving(currentPrimaryFocusController.value))
        }
    }
    val movableSecondary = remember {
        movableContentOf<Modifier> { slotModifier ->
            currentSecondary.value(slotModifier.movableFocusPreserving(currentSecondaryFocusController.value))
        }
    }

    if (useRow) {
        Row(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(horizontalSpacing),
            verticalAlignment = rowVerticalAlignment,
        ) {
            movablePrimary(primaryRowModifier())
            movableSecondary(secondaryRowModifier())
        }
    } else {
        Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(verticalSpacing),
            horizontalAlignment = columnHorizontalAlignment,
        ) {
            movablePrimary(primaryColumnModifier())
            movableSecondary(secondaryColumnModifier())
        }
    }
}

val ADAPTIVE_INPUT_ACTION_ROW_MIN_WIDTH: Dp = 340.dp

/**
 * Pure width- and font-scale-aware predicate deciding whether an input-plus-action row
 * ([AdaptiveInputActionRow]) should stack vertically so the text input never starves below
 * readable width on narrow phones or at large accessibility font scales (`>= 1.5x`).
 */
fun shouldStackAdaptiveInputActionRow(
    maxWidth: Dp,
    fontScale: Float = 1f,
    minRowWidth: Dp = ADAPTIVE_INPUT_ACTION_ROW_MIN_WIDTH,
    collapseFontScale: Float = LARGE_FONT_COLLAPSE_SCALE_THRESHOLD,
): Boolean = maxWidth < minRowWidth || fontScale >= collapseFontScale

/**
 * Shared adaptive input-and-action row backed by [BoxWithConstraints] and
 * [MovableReflowRowOrColumn]. Renders [input] (`Modifier.weight(1f)`) beside [action] on wide
 * viewports and stacks [input] full-width above a full-width [action] when container width drops
 * below [minRowWidth] (`340.dp`) or [currentEffectiveFontScale] reaches [collapseFontScale]
 * (`1.5f`), preserving IME focus and local input state across transitions.
 */
@Composable
fun AdaptiveInputActionRow(
    input: @Composable (Modifier) -> Unit,
    action: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
    horizontalSpacing: Dp = LocalLinkpointLook.current.densityTokens.listSpacing,
    verticalSpacing: Dp = LocalLinkpointLook.current.densityTokens.compactSpacing,
    minRowWidth: Dp = ADAPTIVE_INPUT_ACTION_ROW_MIN_WIDTH,
    collapseFontScale: Float = LARGE_FONT_COLLAPSE_SCALE_THRESHOLD,
    rowVerticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
    actionRowModifier: RowScope.() -> Modifier = { Modifier },
) {
    val effectiveFontScale = currentEffectiveFontScale()
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val stacked = shouldStackAdaptiveInputActionRow(
            maxWidth = maxWidth,
            fontScale = effectiveFontScale,
            minRowWidth = minRowWidth,
            collapseFontScale = collapseFontScale,
        )
        MovableReflowRowOrColumn(
            useRow = !stacked,
            primaryContent = input,
            secondaryContent = action,
            horizontalSpacing = horizontalSpacing,
            verticalSpacing = verticalSpacing,
            rowVerticalAlignment = rowVerticalAlignment,
            primaryRowModifier = { Modifier.weight(1f) },
            secondaryRowModifier = actionRowModifier,
            primaryColumnModifier = { Modifier.fillMaxWidth() },
            secondaryColumnModifier = { Modifier.fillMaxWidth() },
        )
    }
}

/**
 * Indexed movable row-to-column reflow primitive for [slotCount] homogeneous or ordered child
 * slots (such as multi-field numeric input rows). Each slot is wrapped in [movableContentOf]
 * backed by [rememberUpdatedState] and preserves child IME focus across [Row] <-> [Column]
 * breakpoint transitions.
 */
@Composable
fun MovableReflowRowOrColumn(
    useRow: Boolean,
    slotCount: Int,
    modifier: Modifier = Modifier,
    horizontalSpacing: Dp = LocalLinkpointLook.current.densityTokens.listSpacing,
    verticalSpacing: Dp = LocalLinkpointLook.current.densityTokens.compactSpacing,
    rowVerticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
    columnHorizontalAlignment: Alignment.Horizontal = Alignment.Start,
    rowItemModifier: RowScope.(index: Int) -> Modifier = { Modifier.weight(1f) },
    columnItemModifier: ColumnScope.(index: Int) -> Modifier = { Modifier.fillMaxWidth() },
    slotContent: @Composable (index: Int, modifier: Modifier) -> Unit,
) {
    val currentSlotContent = rememberUpdatedState(slotContent)
    val focusControllers = remember(slotCount) {
        List(slotCount) { MovableFocusController(useRow) }
    }
    for (controller in focusControllers) {
        controller.onTransitionKey(useRow)
    }
    val movableSlots = remember(slotCount, focusControllers) {
        List(slotCount) { index ->
            movableContentOf<Modifier> { slotModifier ->
                currentSlotContent.value(
                    index,
                    slotModifier.movableFocusPreserving(focusControllers[index]),
                )
            }
        }
    }

    if (useRow) {
        Row(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(horizontalSpacing),
            verticalAlignment = rowVerticalAlignment,
        ) {
            for (index in 0 until slotCount) {
                movableSlots[index](rowItemModifier(index))
            }
        }
    } else {
        Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(verticalSpacing),
            horizontalAlignment = columnHorizontalAlignment,
        ) {
            for (index in 0 until slotCount) {
                movableSlots[index](columnItemModifier(index))
            }
        }
    }
}

/**
 * Shared responsive X/Y/Z coordinate input layout that renders all three fields in one [Row] on
 * wide viewports and switches to a 2+1 layout (`Row(X, Y)` above full-width `Z`) when compact so
 * 3-digit and 4-digit coordinates remain legible at `360.dp` width and `2.0x` font scale.
 *
 * Wraps each coordinate slot in [movableContentOf] with focus preservation so active IME focus and
 * cursor position survive transitions across [compactWidthThreshold].
 */
@Composable
fun AdaptiveCoordinateInputGroup(
    xField: @Composable (Modifier) -> Unit,
    yField: @Composable (Modifier) -> Unit,
    zField: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
    spacing: Dp = LocalLinkpointLook.current.densityTokens.listSpacing,
    compactWidthThreshold: Dp = AdaptiveActionBarDefaults.COMPACT_WIDTH_THRESHOLD,
) {
    val currentXField = rememberUpdatedState(xField)
    val currentYField = rememberUpdatedState(yField)
    val currentZField = rememberUpdatedState(zField)
    val xFocusController = remember { MovableFocusController(null) }
    val yFocusController = remember { MovableFocusController(null) }
    val zFocusController = remember { MovableFocusController(null) }
    val movableX = remember {
        movableContentOf<Modifier> { slotModifier ->
            currentXField.value(slotModifier.movableFocusPreserving(xFocusController))
        }
    }
    val movableY = remember {
        movableContentOf<Modifier> { slotModifier ->
            currentYField.value(slotModifier.movableFocusPreserving(yFocusController))
        }
    }
    val movableZ = remember {
        movableContentOf<Modifier> { slotModifier ->
            currentZField.value(slotModifier.movableFocusPreserving(zFocusController))
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val isCompact = isCompactActionBarSpace(
            maxWidth = maxWidth,
            fontScale = currentEffectiveFontScale(),
            compactWidthThreshold = compactWidthThreshold,
        )
        xFocusController.onTransitionKey(isCompact)
        yFocusController.onTransitionKey(isCompact)
        zFocusController.onTransitionKey(isCompact)
        if (!isCompact) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing),
            ) {
                movableX(Modifier.weight(1f))
                movableY(Modifier.weight(1f))
                movableZ(Modifier.weight(1f))
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(spacing),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing),
                ) {
                    movableX(Modifier.weight(1f))
                    movableY(Modifier.weight(1f))
                }
                movableZ(Modifier.fillMaxWidth())
            }
        }
    }
}

/**
 * Adaptive equal-weight action button group that renders its children in a single [Row] on wide
 * viewports and stacks them full-width in a [Column] when [isCompactActionBarSpace] is `true`.
 *
 * Each button receives an [itemModifier] (`Modifier.weight(1f)` in row mode,
 * `Modifier.fillMaxWidth()` in stacked column mode), preserving custom button shapes, icons,
 * loaders, `testTag`s, semantics, and `48.dp` touch targets across compact screens and large
 * accessibility font scales.
 */
@Composable
fun AdaptiveActionButtonGroup(
    modifier: Modifier = Modifier,
    horizontalSpacing: Dp = LocalLinkpointLook.current.densityTokens.listSpacing,
    verticalSpacing: Dp = horizontalSpacing,
    compactWidthThreshold: Dp = AdaptiveActionBarDefaults.COMPACT_WIDTH_THRESHOLD,
    verticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
    content: @Composable (itemModifier: Modifier) -> Unit,
) {
    val currentContent = rememberUpdatedState(content)
    val focusController = remember { MovableFocusController(null) }
    val movableContent = remember {
        movableContentOf<Modifier> { itemModifier ->
            currentContent.value(itemModifier)
        }
    }
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .movableFocusPreserving(focusController),
    ) {
        val isCompact = isCompactActionBarSpace(
            maxWidth = maxWidth,
            fontScale = currentEffectiveFontScale(),
            compactWidthThreshold = compactWidthThreshold,
        )
        focusController.onTransitionKey(isCompact)
        if (!isCompact) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(horizontalSpacing),
                verticalAlignment = verticalAlignment,
            ) {
                movableContent(Modifier.weight(1f))
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(verticalSpacing),
            ) {
                movableContent(Modifier.fillMaxWidth())
            }
        }
    }
}

/**
 * Pure predicate determining when a key-value detail row should stack its label above its value
 * rather than splitting horizontal width into side-by-side columns.
 *
 * Stacks when `effectiveFontScale >= stackFontScaleThreshold` (`1.5f` by default) or when both
 * [availableWidth] and [stackWidthThreshold] are specified, [stackWidthThreshold] is positive,
 * and `availableWidth < stackWidthThreshold`.
 */
fun shouldStackAdaptiveKeyValueRow(
    effectiveFontScale: Float,
    stackFontScaleThreshold: Float = 1.5f,
    availableWidth: Dp? = null,
    stackWidthThreshold: Dp? = null,
): Boolean {
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(0f) else 1.0f
    if (safeScale >= stackFontScaleThreshold) return true
    if (
        availableWidth != null &&
        stackWidthThreshold != null &&
        availableWidth.isSpecified &&
        stackWidthThreshold.isSpecified &&
        stackWidthThreshold > 0.dp &&
        availableWidth < stackWidthThreshold
    ) {
        return true
    }
    return false
}

/**
 * Shared adaptive key-value row that pairs [label] and [value] side-by-side at standard font
 * scales and widths, and stacks [label] above [value] when
 * `currentEffectiveFontScale() >= stackFontScaleThreshold` (`1.5f` by default) or when
 * [stackWidthThreshold] is provided and the measured container width is narrower than
 * [stackWidthThreshold], so labels and values never suffer mid-word wrapping or collapse.
 */
@Composable
fun ThemedAdaptiveKeyValueRow(
    label: @Composable (Modifier) -> Unit,
    value: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
    labelWeight: Float? = 0.34f,
    valueWeight: Float = 0.66f,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    verticalSpacing: Dp = LocalLinkpointLook.current.densityTokens.microSpacing,
    rowVerticalAlignment: Alignment.Vertical = Alignment.Top,
    stackFontScaleThreshold: Float = 1.5f,
    stackWidthThreshold: Dp? = null,
) {
    val effectiveFontScale = currentEffectiveFontScale()
    val useWidthThreshold = stackWidthThreshold != null && stackWidthThreshold.isSpecified && stackWidthThreshold > 0.dp
    if (useWidthThreshold) {
        BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
            val stacked = shouldStackAdaptiveKeyValueRow(
                effectiveFontScale = effectiveFontScale,
                stackFontScaleThreshold = stackFontScaleThreshold,
                availableWidth = maxWidth,
                stackWidthThreshold = stackWidthThreshold,
            )
            AdaptiveKeyValueRowContent(
                stacked = stacked,
                label = label,
                value = value,
                modifier = Modifier.fillMaxWidth(),
                labelWeight = labelWeight,
                valueWeight = valueWeight,
                horizontalArrangement = horizontalArrangement,
                verticalSpacing = verticalSpacing,
                rowVerticalAlignment = rowVerticalAlignment,
            )
        }
    } else {
        val stacked = shouldStackAdaptiveKeyValueRow(
            effectiveFontScale = effectiveFontScale,
            stackFontScaleThreshold = stackFontScaleThreshold,
        )
        AdaptiveKeyValueRowContent(
            stacked = stacked,
            label = label,
            value = value,
            modifier = modifier.fillMaxWidth(),
            labelWeight = labelWeight,
            valueWeight = valueWeight,
            horizontalArrangement = horizontalArrangement,
            verticalSpacing = verticalSpacing,
            rowVerticalAlignment = rowVerticalAlignment,
        )
    }
}

@Composable
private fun AdaptiveKeyValueRowContent(
    stacked: Boolean,
    label: @Composable (Modifier) -> Unit,
    value: @Composable (Modifier) -> Unit,
    modifier: Modifier,
    labelWeight: Float?,
    valueWeight: Float,
    horizontalArrangement: Arrangement.Horizontal,
    verticalSpacing: Dp,
    rowVerticalAlignment: Alignment.Vertical,
) {
    if (stacked) {
        Column(
            modifier = modifier,
            verticalArrangement = Arrangement.spacedBy(verticalSpacing),
        ) {
            label(Modifier.fillMaxWidth())
            value(Modifier.fillMaxWidth())
        }
    } else {
        Row(
            modifier = modifier,
            horizontalArrangement = horizontalArrangement,
            verticalAlignment = rowVerticalAlignment,
        ) {
            label(if (labelWeight != null) Modifier.weight(labelWeight) else Modifier)
            value(Modifier.weight(valueWeight))
        }
    }
}
