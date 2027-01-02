package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalFocusRingShape
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

internal fun resolveMasterAudioMuteButtonColors(
    muted: Boolean,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    tonalFloating: Boolean = false,
    highContrast: Boolean = look.highContrast,
): MasterAudioMuteColors = AccessibleControlsDefaults.resolveMasterAudioMuteColors(
    muted = muted,
    surface = colorScheme.surface,
    surfaceContainer = colorScheme.surfaceContainerHigh,
    primary = colorScheme.primary,
    primaryContainer = colorScheme.primaryContainer,
    onPrimaryContainer = colorScheme.onPrimaryContainer,
    onSurfaceVariant = colorScheme.onSurfaceVariant,
    error = colorScheme.error,
    outlineVariant = look.wireframeInactiveBorderColor(colorScheme),
    tonalFloating = tonalFloating,
    overlaySurfaceAlpha = look.hudOverlaySurfaceAlpha,
    brutalist = look.usesWireframeChromePolicy,
    highContrast = highContrast || look.highContrast,
)

/**
 * Shared accessible >= 48.dp master audio mute toggle (`Role.Switch`, `"Mute world audio"`,
 * `"Muted"` / `"Unmuted"` `stateDescription`) used on `LoginScreen`, all `NavChrome` top bars,
 * and `WorldScreen` Zen mode (WCAG 2.2 SC 1.4.2 / Technique G170 / SC 4.1.2).
 */
@Composable
fun MasterAudioMuteButton(
    muted: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    tonalFloating: Boolean = false,
    minSize: Dp = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val view = LocalView.current
    val hapticsEnabled = LocalHapticsEnabled.current
    val performUiAudio = rememberUiAudioPerformer()
    val colors = resolveMasterAudioMuteButtonColors(
        muted = muted,
        look = look,
        colorScheme = cs,
        tonalFloating = tonalFloating,
        highContrast = LocalHighContrastEnabled.current || look.highContrast,
    )
    val interactionSource = remember { MutableInteractionSource() }
    val isRetroBevel = look.usesRetroBevelChrome()
    val isSkeuomorphBevel = look.usesSkeuomorphTactileBevel()
    val bevelPolarity = rememberRetroBevelPolarity(
        look = look,
        interactionSource = interactionSource,
        selectedOrChecked = muted,
    )
    val isSkeuomorphPressed = if (isSkeuomorphBevel) {
        interactionSource.collectIsPressedAsState().value
    } else {
        false
    }
    val shape = look.buttonShape
    val masterAudioMuteLabel = stringResource(UiComponentsR.string.shell_master_audio_mute_label)
    val masterAudioMutedLabel = viewerStringResource("shell_master_audio_mute_state_muted", "Muted")
    val masterAudioUnmutedLabel = viewerStringResource("shell_master_audio_mute_state_unmuted", "Unmuted")

    CompositionLocalProvider(LocalFocusRingShape provides shape) {
        Box(
            modifier = modifier
                .defaultMinSize(
                    minWidth = minSize,
                    minHeight = minSize,
                )
                .minimumInteractiveComponentSize()
                .linkpointFocusRingIndicator(interactionSource, shape = shape)
                .clip(shape)
                .background(colors.containerColor, shape)
                .themedInteractiveState(
                    interactionSource = interactionSource,
                    enabled = true,
                    shape = shape,
                )
                .then(
                    when {
                        isRetroBevel -> Modifier.retroBevelChrome(
                            look = look,
                            polarity = bevelPolarity,
                        )

                        isSkeuomorphBevel -> Modifier.roundedTactileBevel(
                            cornerRadius = layout.cornerSmall.coerceAtLeast(8.dp),
                            raised = !(muted || isSkeuomorphPressed),
                            drawRim = true,
                            rimColor = colors.borderColor,
                        )

                        else -> resolveMasterAudioMuteButtonBorder(look, colors.borderColor)?.let { border ->
                            Modifier.themedBorder(
                                border = border,
                                shape = shape,
                            )
                        } ?: Modifier
                    },
                )
                // ui-audio-primitive: AccessibleSwitchRow wraps toggleable with UI audio
                .toggleable(
                    value = muted,
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    role = Role.Switch,
                    onValueChange = { nextMuted ->
                        LinkpointHaptics.performToggle(view, !nextMuted, hapticsEnabled)
                        onToggle()
                        LinkpointUiAudio.performToggle(performUiAudio, !nextMuted)
                    },
                )
                .semantics(mergeDescendants = true) {
                    contentDescription = masterAudioMuteLabel
                    stateDescription = AccessibleControlsDefaults.masterAudioMuteStateDescription(
                        muted,
                        masterAudioMutedLabel,
                        masterAudioUnmutedLabel,
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (muted) LinkpointIcons.Media.VolumeMuted else LinkpointIcons.Media.VolumeOn,
                contentDescription = null,
                tint = colors.iconTint,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

/**
 * Accessible >= 48.dp setting row merging [title], optional [summary], and a Material 3 [Switch]
 * into a single `Role.Switch` TalkBack/Switch-Access focus stop (`onCheckedChange = null` on the
 * inner indicator).
 */
@Composable
fun ThemedSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    enabled: Boolean = true,
    leadingContent: (@Composable () -> Unit)? = null,
    titleAccessory: (@Composable () -> Unit)? = null,
    invertAudioCue: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val view = LocalView.current
    val hapticsEnabled = LocalHapticsEnabled.current
    val performUiAudio = rememberUiAudioPerformer()
    val rowShape = look.tileShape
    val rowVerticalPadding = look.densityTokens.rowVerticalPadding
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    val stateTokens = rememberThemedControlStateTokens()
    CompositionLocalProvider(LocalFocusRingShape provides rowShape) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
                .clip(rowShape)
                .themedInteractiveState(
                    interactionSource = interactionSource,
                    enabled = enabled,
                    shape = rowShape,
                    stateTokens = stateTokens,
                )
                // ui-audio-primitive: AccessibleCheckboxRow wraps toggleable with UI audio
                .toggleable(
                    value = checked,
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    enabled = enabled,
                    role = Role.Switch,
                    onValueChange = { next ->
                        LinkpointHaptics.performToggle(view, next, hapticsEnabled)
                        onCheckedChange(next)
                        LinkpointUiAudio.performToggle(performUiAudio, if (invertAudioCue) !next else next)
                    },
                )
                .padding(vertical = rowVerticalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            leadingContent?.invoke()
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (enabled) cs.onSurface else stateTokens.listRowDisabledTitleColor,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    titleAccessory?.invoke()
                }
                if (!summary.isNullOrBlank()) {
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (enabled) cs.onSurfaceVariant else stateTokens.disabledSupportingTextColor,
                    )
                }
            }
            SkinSwitchIndicator(
                checked = checked,
                enabled = enabled,
                hovered = isHovered,
                pressed = isPressed,
            )
        }
    }
}

/**
 * Accessible >= 48.dp checkbox row merging [title], optional [summary], and a Material 3 [Checkbox]
 * into a single `Role.Checkbox` TalkBack/Switch-Access focus stop (`onCheckedChange = null` on the
 * inner indicator).
 */
@Composable
fun ThemedCheckboxRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    enabled: Boolean = true,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val view = LocalView.current
    val hapticsEnabled = LocalHapticsEnabled.current
    val performUiAudio = rememberUiAudioPerformer()
    val rowShape = look.tileShape
    val rowVerticalPadding = look.densityTokens.rowVerticalPadding
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    val stateTokens = rememberThemedControlStateTokens()
    CompositionLocalProvider(LocalFocusRingShape provides rowShape) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
                .clip(rowShape)
                .themedInteractiveState(
                    interactionSource = interactionSource,
                    enabled = enabled,
                    shape = rowShape,
                    stateTokens = stateTokens,
                )
                // ui-audio-primitive: AccessibleSwitchControl wraps toggleable with UI audio
                .toggleable(
                    value = checked,
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    enabled = enabled,
                    role = Role.Checkbox,
                    onValueChange = { next ->
                        LinkpointHaptics.performToggle(view, next, hapticsEnabled)
                        onCheckedChange(next)
                        LinkpointUiAudio.performToggle(performUiAudio, next)
                    },
                )
                .padding(vertical = rowVerticalPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SkinCheckboxIndicator(
                checked = checked,
                enabled = enabled,
                hovered = isHovered,
                pressed = isPressed,
            )
            Spacer(Modifier.width(LocalLinkpointDensity.current.listSpacing))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (enabled) cs.onSurface else stateTokens.listRowDisabledTitleColor,
                )
                if (!summary.isNullOrBlank()) {
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (enabled) cs.onSurfaceVariant else stateTokens.disabledSupportingTextColor,
                    )
                }
            }
            if (trailingContent != null) {
                Spacer(Modifier.width(LocalLinkpointDensity.current.listSpacing))
                trailingContent()
            }
        }
    }
}

/**
 * Accessible >= 48.dp radio option row merging [title], optional [summary], optional [leadingPreview],
 * and a Material 3 [RadioButton] into a single `Role.RadioButton` focus stop (`onClick = null` on the
 * inner indicator). Wrap groups of [ThemedRadioRow] in `Modifier.selectableGroup()`.
 */
@Composable
fun ThemedRadioRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource? = null,
    leadingPreview: (@Composable () -> Unit)? = null,
    titleAccessory: (@Composable () -> Unit)? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val performHaptic = rememberHapticPerformer()
    val performUiAudio = rememberUiAudioPerformer()
    val rowShape = look.tileShape
    val rowVerticalPadding = look.densityTokens.rowVerticalPadding
    val resolvedInteractionSource = interactionSource ?: remember { MutableInteractionSource() }
    val isHovered by resolvedInteractionSource.collectIsHoveredAsState()
    val isPressed by resolvedInteractionSource.collectIsPressedAsState()
    val stateTokens = rememberThemedControlStateTokens()
    CompositionLocalProvider(LocalFocusRingShape provides rowShape) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
                .clip(rowShape)
                .themedInteractiveState(
                    interactionSource = resolvedInteractionSource,
                    enabled = enabled,
                    shape = rowShape,
                    stateTokens = stateTokens,
                )
                // ui-audio-primitive: AccessibleRadioRow wraps selectable with UI audio
                .selectable(
                    selected = selected,
                    interactionSource = resolvedInteractionSource,
                    indication = LocalIndication.current,
                    enabled = enabled,
                    role = Role.RadioButton,
                    onClick = {
                        if (!selected) {
                            performHaptic(HapticEffect.SELECTION_TICK)
                            performUiAudio(UiInteractionSound.SELECTION_TICK)
                        }
                        onClick()
                    },
                )
                .padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = rowVerticalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            SkinRadioIndicator(
                selected = selected,
                enabled = enabled,
                hovered = isHovered,
                pressed = isPressed,
            )
            leadingPreview?.invoke()
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (enabled) cs.onSurface else stateTokens.listRowDisabledTitleColor,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    titleAccessory?.invoke()
                }
                if (!summary.isNullOrBlank()) {
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (enabled) cs.onSurfaceVariant else stateTokens.disabledSupportingTextColor,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            trailingContent?.invoke(this)
        }
    }
}

/**
 * Single menu entry rendered inside [ThemedOverflowActionMenu] with guaranteed `48.dp` height,
 * semantic coloring for destructive actions, and preserved [testTag] for UI automation.
 */
data class OverflowMenuAction(
    val label: String,
    val onClick: () -> Unit,
    val icon: ImageVector? = null,
    val enabled: Boolean = true,
    val destructive: Boolean = false,
    val testTag: String? = null,
    val playInteractionSound: Boolean = true,
    val trailingContent: (@Composable () -> Unit)? = null,
)

/**
 * Shared progressive-disclosure overflow menu (`48.dp` trigger + themed [DropdownMenu]) so
 * headers and resident rows stay unclipped on `320.dp` viewports and at `200%` text scale
 * (WCAG 2.2 SC 1.4.4 / SC 1.4.10, Technique C31).
 */
@Composable
fun ThemedOverflowActionMenu(
    actions: List<OverflowMenuAction>,
    modifier: Modifier = Modifier,
    contentDescription: String = viewerStringResource("inventory_preview_more_actions", "More actions"),
    icon: ImageVector = LinkpointIcons.Action.MoreVertical,
    iconTint: Color = LocalContentColor.current,
    triggerTestTag: String? = null,
    menuTestTag: String? = null,
    playInteractionSound: Boolean = true,
    triggerMinSize: Dp = 48.dp,
    stateDescription: String? = null,
    triggerBadge: (@Composable () -> Unit)? = null,
) {
    if (actions.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }

    Box(modifier = modifier) {
        ThemedIconButton(
            onClick = { expanded = true },
            minSize = triggerMinSize,
            stateDescription = stateDescription,
            modifier = Modifier
                .defaultMinSize(minWidth = triggerMinSize, minHeight = triggerMinSize)
                .minimumInteractiveComponentSize()
                .then(if (triggerTestTag != null) Modifier.testTag(triggerTestTag) else Modifier),
            playInteractionSound = playInteractionSound,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = iconTint,
            )
        }
        if (triggerBadge != null) {
            Box(
                modifier = Modifier.align(Alignment.TopEnd),
            ) {
                triggerBadge()
            }
        }
        ThemedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = if (menuTestTag != null) Modifier.testTag(menuTestTag) else Modifier,
        ) {
            val contentCs = MaterialTheme.colorScheme
            val stateTokens = rememberThemedControlStateTokens()
            for (action in actions) {
                val fg = when {
                    !action.enabled -> if (action.destructive) {
                        stateTokens.destructiveDisabledContentColor
                    } else {
                        stateTokens.dropdownDisabledContentColor
                    }

                    action.destructive -> contentCs.error

                    else -> contentCs.onSurface
                }
                val iconFg = when {
                    !action.enabled -> if (action.destructive) {
                        stateTokens.destructiveDisabledContentColor
                    } else {
                        stateTokens.dropdownDisabledContentColor
                    }

                    action.destructive -> contentCs.error

                    else -> contentCs.onSurfaceVariant
                }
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
                    trailingIcon = action.trailingContent,
                    enabled = action.enabled,
                    onClick = {
                        expanded = false
                        action.onClick()
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .then(if (action.testTag != null) Modifier.testTag(action.testTag) else Modifier),
                    playInteractionSound = playInteractionSound && action.playInteractionSound,
                )
            }
        }
    }
}

/**
 * Shared wrapping action/chip container built on [FlowRow] so button bars and filter strips
 * reflow cleanly onto multiple lines at `320.dp` width and `200%` text scale (Technique C31).
 */
@Composable
fun ThemedFlowActionRow(
    modifier: Modifier = Modifier,
    horizontalSpacing: Dp = 8.dp,
    verticalSpacing: Dp = 6.dp,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(horizontalSpacing),
    itemVerticalAlignment: Alignment.Vertical = Alignment.Top,
    fillMaxWidth: Boolean = true,
    content: @Composable FlowRowScope.() -> Unit,
) {
    FlowRow(
        modifier = if (fillMaxWidth) modifier.fillMaxWidth() else modifier,
        horizontalArrangement = horizontalArrangement,
        verticalArrangement = Arrangement.spacedBy(verticalSpacing),
        itemVerticalAlignment = itemVerticalAlignment,
        content = content,
    )
}

/**
 * Shared adaptive selection action bar pairing a [summary] slot with a wrapping [actions] slot.
 *
 * Measures available bar width via [BoxWithConstraints] and switches between:
 * - A single horizontal row on wide viewports (`maxWidth >= singleRowMinWidth` at standard font
 *   scale) with the summary on the start (`weight(1f)`) and a bounded wrapping action strip on the
 *   end (`fillMaxWidth = false`) so actions never starve the summary column.
 * - A stacked two-tier layout on compact viewports or high effective font scales
 *   (`>= AdaptiveActionBarDefaults.COMPACT_FONT_SCALE_THRESHOLD`, `1.3x`, including in-app Large
 *   Type) with full-width [summary] above a wrapping [ThemedFlowActionRow] so controls never
 *   collapse to zero width.
 */
@Composable
fun ThemedSelectionActionBar(
    summary: @Composable () -> Unit,
    actions: @Composable FlowRowScope.() -> Unit,
    modifier: Modifier = Modifier,
    role: ThemedSurfaceRole = ThemedSurfaceRole.TILE,
    shape: Shape? = null,
    containerColor: Color? = null,
    contentPadding: PaddingValues? = null,
    horizontalSpacing: Dp? = null,
    verticalSpacing: Dp? = null,
    singleRowMinWidth: Dp = 480.dp,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val resolvedContentPadding = contentPadding ?: PaddingValues(
        horizontal = densityTokens.cardPadding,
        vertical = densityTokens.rowVerticalPadding,
    )
    val resolvedHorizontalSpacing = horizontalSpacing ?: densityTokens.listSpacing
    val resolvedVerticalSpacing = verticalSpacing ?: densityTokens.listSpacing
    val fontScale = currentEffectiveFontScale()

    ThemedSurface(
        role = role,
        shape = shape,
        containerColor = containerColor,
        contentPadding = resolvedContentPadding,
        modifier = modifier.fillMaxWidth(),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val availableWidth = maxWidth
            val useSingleRow = availableWidth >= singleRowMinWidth &&
                fontScale < AdaptiveActionBarDefaults.COMPACT_FONT_SCALE_THRESHOLD
            if (useSingleRow) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(resolvedHorizontalSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        summary()
                    }
                    ThemedFlowActionRow(
                        modifier = Modifier.widthIn(max = availableWidth * 0.6f),
                        horizontalSpacing = resolvedHorizontalSpacing,
                        verticalSpacing = resolvedVerticalSpacing,
                        horizontalArrangement = Arrangement.spacedBy(resolvedHorizontalSpacing, Alignment.End),
                        fillMaxWidth = false,
                        content = actions,
                    )
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(resolvedVerticalSpacing),
                ) {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        summary()
                    }
                    ThemedFlowActionRow(
                        horizontalSpacing = resolvedHorizontalSpacing,
                        verticalSpacing = resolvedVerticalSpacing,
                        fillMaxWidth = true,
                        content = actions,
                    )
                }
            }
        }
    }
}

/**
 * Compact theme-aware inline status text applying [Modifier.linkpointPoliteStatus]
 * (`LiveRegionMode.Polite`, default) or [Modifier.linkpointAssertiveAlert]
 * (`LiveRegionMode.Assertive`) per WCAG 2.2 SC 4.1.3 (Techniques ARIA22 & ARIA19) and
 * SC 3.3.1 (Error Identification).
 */
@Composable
fun ThemedInlineStatusText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.error,
    style: TextStyle = MaterialTheme.typography.bodySmall,
    liveRegionMode: LiveRegionMode = LiveRegionMode.Polite,
    announcement: String? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    val liveRegionModifier = when (liveRegionMode) {
        LiveRegionMode.Assertive -> Modifier.linkpointAssertiveAlert(announcement = announcement)
        else -> Modifier.linkpointPoliteStatus(announcement = announcement)
    }
    Text(
        text = text,
        style = style,
        color = color,
        maxLines = maxLines,
        overflow = overflow,
        modifier = modifier.then(liveRegionModifier),
    )
}

/**
 * Shared accessible dropdown selector wrapping a clickable [Surface] and [DropdownMenu] with
 * `Role.Button`, explicit field [label] and [selectedValue] semantics, localized expanded/collapsed
 * `stateDescription` (`ViewerResourceBridge.stringResByName("a11y_state_expanded", "Expanded")` / `ViewerResourceBridge.stringResByName("a11y_state_collapsed", "Collapsed")`, WCAG 2.2
 * SC 4.1.2, Technique G10), `48.dp` minimum height, and
 * [Modifier.linkpointFocusRingIndicator] (WCAG 2.2 SC 2.4.7, Techniques G195 & C40).
 */
@Composable
fun ThemedDropdownSelector(
    label: String,
    selectedValue: String,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    showLabel: Boolean = false,
    expandedStateLabel: String = viewerStringResource("a11y_state_expanded", "Expanded"),
    collapsedStateLabel: String = viewerStringResource("a11y_state_collapsed", "Collapsed"),
    menuModifier: Modifier = Modifier,
    menuContent: @Composable ColumnScope.() -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val resolvedShape = resolveThemedDropdownSelectorShape(
        look = look,
        showLabel = showLabel,
        label = label,
    )
    val tonalExpanded = expanded && look.look.card == CardStyle.TONAL && !look.highContrast
    val containerColor = if (tonalExpanded) cs.secondaryContainer else look.inputContainer
    Box(modifier = Modifier.fillMaxWidth()) {
        ThemedClickableSurface(
            onClick = { onExpandedChange(!expanded) },
            enabled = enabled,
            selected = expanded,
            shape = resolvedShape,
            color = containerColor,
            border = resolveThemedDropdownSelectorBorder(look = look, expanded = expanded),
            allowRuleBorderRouting = false,
            allowNeutralCardFillNormalization = false,
            modifier = modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
                .semantics(
                    mergeDescendants = true,
                    properties = AccessibleControlsDefaults.buildDropdownSelectorSemantics(
                        label = label,
                        selectedValue = selectedValue,
                        expanded = expanded,
                        expandedStateLabel = expandedStateLabel,
                        collapsedStateLabel = collapsedStateLabel,
                    ),
                ),
        ) {
            val surfaceCs = MaterialTheme.colorScheme
            val surfaceLook = LocalLinkpointLook.current
            val primaryTextColor = when {
                !enabled -> surfaceCs.onSurfaceVariant
                tonalExpanded -> surfaceCs.onSecondaryContainer
                else -> surfaceLook.inputTextColor
            }
            val secondaryTextColor = if (tonalExpanded) surfaceCs.onSecondaryContainer else surfaceCs.onSurfaceVariant
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding, vertical = LocalLinkpointDensity.current.cardPadding),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showLabel && label.isNotBlank()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = secondaryTextColor,
                        )
                        Text(
                            text = selectedValue,
                            style = MaterialTheme.typography.bodyMedium,
                            color = primaryTextColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    Text(
                        text = selectedValue,
                        style = MaterialTheme.typography.bodyMedium,
                        color = primaryTextColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
                Icon(
                    imageVector = LinkpointIcons.Nav.ArrowDropDown,
                    contentDescription = null,
                    tint = secondaryTextColor,
                )
            }
        }
        ThemedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { onExpandedChange(false) },
            modifier = menuModifier,
            content = menuContent,
        )
    }
}

/**
 * Accessible >= 48.dp expandable disclosure row that merges descendant semantics, exposes
 * localized expanded/collapsed `stateDescription` (`ViewerResourceBridge.stringResByName("a11y_state_expanded", "Expanded")` /
 * `ViewerResourceBridge.stringResByName("a11y_state_collapsed", "Collapsed")`), semantic [role], optional [onClickLabel], and a theme-aligned
 * focus ring indicator (WCAG 2.2 SC 4.1.2, SC 1.3.1, SC 2.4.7, SC 2.5.8).
 */
@Composable
fun ThemedExpandableRow(
    expanded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    role: Role = Role.Button,
    onClickLabel: String? = null,
    contentDescription: String? = null,
    expandedStateLabel: String = viewerStringResource("a11y_state_expanded", "Expanded"),
    collapsedStateLabel: String = viewerStringResource("a11y_state_collapsed", "Collapsed"),
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    horizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    verticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
    interactionSource: MutableInteractionSource? = null,
    sound: UiInteractionSound? = if (!expanded) UiInteractionSound.TOGGLE_ON else UiInteractionSound.TOGGLE_OFF,
    content: @Composable RowScope.() -> Unit,
) {
    val look = LocalLinkpointLook.current
    val resolvedInteractionSource = interactionSource ?: remember { MutableInteractionSource() }
    val rowShape = look.tileShape
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
            .themedEnabledState(enabled)
            .themedInteractiveState(
                interactionSource = resolvedInteractionSource,
                enabled = enabled,
                shape = rowShape,
            )
            .linkpointFocusRingIndicator(resolvedInteractionSource, shape = rowShape)
            .semantics(mergeDescendants = true) {
                if (!contentDescription.isNullOrBlank()) {
                    this.contentDescription = contentDescription
                }
            }
            .linkpointExpandableSemantics(
                expanded = expanded,
                role = role,
                onClickLabel = onClickLabel,
                expandedStateLabel = expandedStateLabel,
                collapsedStateLabel = collapsedStateLabel,
                mergeDescendants = true,
            )
            .audioClickable(
                interactionSource = resolvedInteractionSource,
                indication = LocalIndication.current,
                enabled = enabled,
                onClickLabel = onClickLabel,
                role = role,
                sound = sound,
                onClick = onClick,
            )
            .padding(contentPadding),
        horizontalArrangement = horizontalArrangement,
        verticalAlignment = verticalAlignment,
        content = content,
    )
}

fun resolveMasterAudioMuteButtonBorder(
    look: ResolvedLook,
    borderColor: Color,
): BorderStroke? = if (look.look.card == CardStyle.TONAL && !look.highContrast) {
    null
} else {
    look.borderStroke(borderColor)
}

fun resolveThemedDropdownSelectorBorder(
    look: ResolvedLook,
    expanded: Boolean,
): BorderStroke? = if (look.look.card == CardStyle.TONAL && !look.highContrast) {
    null
} else {
    look.borderStroke(if (expanded) look.inputFocusedBorder else look.inputUnfocusedBorder)
}

/**
 * Resolves the container [Shape] for [ThemedDropdownSelector]. When [showLabel] is enabled with a
 * non-blank [label], the trigger stacks label and value vertically and uses
 * [ResolvedLook.multilineInputShape] so tall LCARS selectors keep bounded trailing corners;
 * single-line unlabeled triggers preserve [ResolvedLook.inputShape].
 */
fun resolveThemedDropdownSelectorShape(
    look: ResolvedLook,
    showLabel: Boolean,
    label: String,
): Shape = if (showLabel && label.isNotBlank()) {
    look.multilineInputShape
} else {
    look.inputShape
}
