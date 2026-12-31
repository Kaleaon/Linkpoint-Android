package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.LayoutScopeMarker
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Scope for [ThemedRadioChipGroup] extending [FlowRowScope] so callers can mix standard
 * [RadioChip] options with custom selectable children (such as color swatches using
 * `Modifier.audioSelectable(..., role = Role.RadioButton)`) inside the same `SelectableGroup`
 * container.
 */
@LayoutScopeMarker
@Immutable
interface ThemedRadioChipGroupScope : FlowRowScope {
    @Composable
    fun RadioChip(
        selected: Boolean,
        onClick: () -> Unit,
        label: @Composable () -> Unit,
        modifier: Modifier = Modifier,
        enabled: Boolean = true,
        leadingIcon: (@Composable () -> Unit)? = null,
        shape: Shape? = null,
        playInteractionSound: Boolean = true,
        respectLookChips: Boolean = false,
        compactHairline: Boolean = false,
        interactionSource: MutableInteractionSource? = null,
        accent: Color? = null,
        contentDescription: String? = null,
        stateDescription: String? = null,
        accessibilityLabel: String? = null,
        trailingContent: (@Composable RowScope.() -> Unit)? = null,
        onClickLabel: String? = null,
    )

    @Composable
    fun RadioChip(
        label: String,
        selected: Boolean,
        onClick: () -> Unit,
        modifier: Modifier = Modifier,
        icon: ImageVector? = null,
        accent: Color? = null,
        enabled: Boolean = true,
        contentDescription: String? = null,
        stateDescription: String? = null,
        accessibilityLabel: String? = null,
        playInteractionSound: Boolean = true,
        shape: Shape? = null,
        respectLookChips: Boolean = false,
        interactionSource: MutableInteractionSource? = null,
        trailingContent: (@Composable RowScope.() -> Unit)? = null,
        leadingContent: (@Composable () -> Unit)? = null,
        onClickLabel: String? = null,
        labelMaxLines: Int = 1,
    )
}

private class ThemedRadioChipGroupScopeImpl(
    private val flowRowScope: FlowRowScope,
) : ThemedRadioChipGroupScope,
    FlowRowScope by flowRowScope {

    @Composable
    override fun RadioChip(
        selected: Boolean,
        onClick: () -> Unit,
        label: @Composable () -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        leadingIcon: (@Composable () -> Unit)?,
        shape: Shape?,
        playInteractionSound: Boolean,
        respectLookChips: Boolean,
        compactHairline: Boolean,
        interactionSource: MutableInteractionSource?,
        accent: Color?,
        contentDescription: String?,
        stateDescription: String?,
        accessibilityLabel: String?,
        trailingContent: (@Composable RowScope.() -> Unit)?,
        onClickLabel: String?,
    ) {
        ThemedChip(
            onClick = onClick,
            label = label,
            modifier = Modifier
                .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
                .then(modifier),
            selected = selected,
            enabled = enabled,
            leadingIcon = leadingIcon,
            shape = shape,
            playInteractionSound = playInteractionSound,
            respectLookChips = respectLookChips,
            compactHairline = compactHairline,
            interactionSource = interactionSource,
            role = Role.RadioButton,
            accent = accent,
            contentDescription = contentDescription,
            stateDescription = stateDescription,
            accessibilityLabel = accessibilityLabel,
            trailingContent = trailingContent,
            onClickLabel = onClickLabel,
        )
    }

    @Composable
    override fun RadioChip(
        label: String,
        selected: Boolean,
        onClick: () -> Unit,
        modifier: Modifier,
        icon: ImageVector?,
        accent: Color?,
        enabled: Boolean,
        contentDescription: String?,
        stateDescription: String?,
        accessibilityLabel: String?,
        playInteractionSound: Boolean,
        shape: Shape?,
        respectLookChips: Boolean,
        interactionSource: MutableInteractionSource?,
        trailingContent: (@Composable RowScope.() -> Unit)?,
        leadingContent: (@Composable () -> Unit)?,
        onClickLabel: String?,
        labelMaxLines: Int,
    ) {
        ThemedChip(
            label = label,
            onClick = onClick,
            modifier = Modifier
                .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
                .then(modifier),
            icon = icon,
            accent = accent,
            role = Role.RadioButton,
            selected = selected,
            enabled = enabled,
            contentDescription = contentDescription,
            stateDescription = stateDescription,
            accessibilityLabel = accessibilityLabel,
            playInteractionSound = playInteractionSound,
            shape = shape,
            respectLookChips = respectLookChips,
            interactionSource = interactionSource,
            trailingContent = trailingContent,
            leadingContent = leadingContent,
            onClickLabel = onClickLabel,
            labelMaxLines = labelMaxLines,
        )
    }
}

/**
 * Shared single-choice radio chip group built on [ThemedFlowActionRow].
 *
 * Attaches [Modifier.selectableGroup] to the wrapping container so TalkBack and Switch Access
 * announce mutually exclusive options as a grouped radio set (WCAG 2.2 SC 1.3.1 & SC 4.1.2).
 * Use [ThemedRadioChipGroupScope.RadioChip] for standard chip options or place custom selectable
 * children (e.g. color swatches with `Modifier.audioSelectable(..., role = Role.RadioButton)`)
 * directly in [content].
 */
@Composable
fun ThemedRadioChipGroup(
    modifier: Modifier = Modifier,
    horizontalSpacing: Dp = 8.dp,
    verticalSpacing: Dp = 6.dp,
    horizontalArrangement: Arrangement.Horizontal? = null,
    itemVerticalAlignment: Alignment.Vertical = Alignment.Top,
    fillMaxWidth: Boolean = true,
    content: @Composable ThemedRadioChipGroupScope.() -> Unit,
) {
    val groupModifier = modifier.selectableGroup()
    if (horizontalArrangement != null) {
        ThemedFlowActionRow(
            modifier = groupModifier,
            horizontalSpacing = horizontalSpacing,
            verticalSpacing = verticalSpacing,
            horizontalArrangement = horizontalArrangement,
            itemVerticalAlignment = itemVerticalAlignment,
            fillMaxWidth = fillMaxWidth,
        ) {
            val scope = remember(this) { ThemedRadioChipGroupScopeImpl(this) }
            scope.content()
        }
    } else {
        ThemedFlowActionRow(
            modifier = groupModifier,
            horizontalSpacing = horizontalSpacing,
            verticalSpacing = verticalSpacing,
            itemVerticalAlignment = itemVerticalAlignment,
            fillMaxWidth = fillMaxWidth,
        ) {
            val scope = remember(this) { ThemedRadioChipGroupScopeImpl(this) }
            scope.content()
        }
    }
}

/**
 * Shared independent boolean toggle chip requiring an explicit [checked] state.
 *
 * Delegates to [ThemedChip] with `checked = checked` and `role = Role.Checkbox` so both
 * chip-enabled look packs (`FilterChip` + `resolveThemedChipSemanticsModifier`) and chip-disabled
 * hairline packs (`ThemedHairlineChipTab` + `Modifier.audioToggleable`) always expose
 * `Role.Checkbox` and `ToggleableState(checked)` (WCAG 2.2 SC 4.1.2).
 */
@Composable
fun ThemedToggleChip(
    checked: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null,
    shape: Shape? = null,
    playInteractionSound: Boolean = true,
    respectLookChips: Boolean = false,
    compactHairline: Boolean = false,
    interactionSource: MutableInteractionSource? = null,
    accent: Color? = null,
    contentDescription: String? = null,
    stateDescription: String? = null,
    accessibilityLabel: String? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
    onClickLabel: String? = null,
) {
    ThemedChip(
        onClick = onClick,
        label = label,
        modifier = Modifier
            .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
            .then(modifier),
        enabled = enabled,
        leadingIcon = leadingIcon,
        shape = shape,
        playInteractionSound = playInteractionSound,
        respectLookChips = respectLookChips,
        compactHairline = compactHairline,
        interactionSource = interactionSource,
        checked = checked,
        role = Role.Checkbox,
        accent = accent,
        contentDescription = contentDescription,
        stateDescription = stateDescription,
        accessibilityLabel = accessibilityLabel,
        trailingContent = trailingContent,
        onClickLabel = onClickLabel,
    )
}

/**
 * String-label overload of [ThemedToggleChip] requiring an explicit [checked] state.
 */
@Composable
fun ThemedToggleChip(
    label: String,
    checked: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    accent: Color? = null,
    enabled: Boolean = true,
    contentDescription: String? = null,
    stateDescription: String? = null,
    accessibilityLabel: String? = null,
    playInteractionSound: Boolean = true,
    shape: Shape? = null,
    respectLookChips: Boolean = false,
    interactionSource: MutableInteractionSource? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
    leadingContent: (@Composable () -> Unit)? = null,
    onClickLabel: String? = null,
    labelMaxLines: Int = 1,
) {
    ThemedChip(
        label = label,
        onClick = onClick,
        modifier = Modifier
            .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
            .then(modifier),
        icon = icon,
        accent = accent,
        role = Role.Checkbox,
        checked = checked,
        enabled = enabled,
        contentDescription = contentDescription,
        stateDescription = stateDescription,
        accessibilityLabel = accessibilityLabel,
        playInteractionSound = playInteractionSound,
        shape = shape,
        respectLookChips = respectLookChips,
        interactionSource = interactionSource,
        trailingContent = trailingContent,
        leadingContent = leadingContent,
        onClickLabel = onClickLabel,
        labelMaxLines = labelMaxLines,
    )
}

/**
 * Shared stateless one-shot action chip omitting `selected` and `checked` state.
 *
 * Delegates directly to [ThemedChip] with `selected = null`, `checked = null`, and
 * `role = Role.Button` while enforcing [AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT]
 * so TalkBack announces a stateless button without a spurious "not selected" state
 * (WCAG 2.2 SC 4.1.2).
 */
@Composable
fun ThemedActionChip(
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null,
    shape: Shape? = null,
    playInteractionSound: Boolean = true,
    respectLookChips: Boolean = false,
    compactHairline: Boolean = false,
    interactionSource: MutableInteractionSource? = null,
    accent: Color? = null,
    contentDescription: String? = null,
    stateDescription: String? = null,
    accessibilityLabel: String? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
    onClickLabel: String? = null,
) {
    ThemedChip(
        onClick = onClick,
        label = label,
        modifier = Modifier
            .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
            .then(modifier),
        selected = null,
        enabled = enabled,
        leadingIcon = leadingIcon,
        shape = shape,
        playInteractionSound = playInteractionSound,
        respectLookChips = respectLookChips,
        compactHairline = compactHairline,
        interactionSource = interactionSource,
        checked = null,
        role = Role.Button,
        accent = accent,
        contentDescription = contentDescription,
        stateDescription = stateDescription,
        accessibilityLabel = accessibilityLabel,
        trailingContent = trailingContent,
        onClickLabel = onClickLabel,
    )
}

/**
 * String-label overload of [ThemedActionChip] for stateless one-shot actions.
 */
@Composable
fun ThemedActionChip(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    accent: Color? = null,
    enabled: Boolean = true,
    contentDescription: String? = null,
    stateDescription: String? = null,
    accessibilityLabel: String? = null,
    playInteractionSound: Boolean = true,
    shape: Shape? = null,
    respectLookChips: Boolean = false,
    interactionSource: MutableInteractionSource? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
    leadingContent: (@Composable () -> Unit)? = null,
    onClickLabel: String? = null,
    labelMaxLines: Int = 1,
) {
    ThemedChip(
        label = label,
        onClick = onClick,
        modifier = Modifier
            .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
            .then(modifier),
        icon = icon,
        accent = accent,
        role = Role.Button,
        selected = null,
        checked = null,
        enabled = enabled,
        contentDescription = contentDescription,
        stateDescription = stateDescription,
        accessibilityLabel = accessibilityLabel,
        playInteractionSound = playInteractionSound,
        shape = shape,
        respectLookChips = respectLookChips,
        interactionSource = interactionSource,
        trailingContent = trailingContent,
        leadingContent = leadingContent,
        onClickLabel = onClickLabel,
        labelMaxLines = labelMaxLines,
    )
}
