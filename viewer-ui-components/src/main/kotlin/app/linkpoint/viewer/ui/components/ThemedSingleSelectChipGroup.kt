package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import app.linkpoint.viewer.theme.LocalLinkpointLook

/**
 * Shared single-select chip group built on [ThemedFlowActionRow], [Modifier.selectableGroup], and
 * [ThemedChip] with [Role.RadioButton].
 *
 * Exposes radio role and group membership to TalkBack (WCAG 2.2 SC 1.3.1 Technique G115, SC 4.1.2
 * Technique G10) while preserving wrapping reflow and minimum 48dp touch targets.
 */
@Composable
fun <T> ThemedSingleSelectChipGroup(
    options: List<T>,
    isSelected: (T) -> Boolean,
    onSelect: (T) -> Unit,
    optionLabel: @Composable (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    optionEnabled: (T) -> Boolean = { true },
    optionModifier: (T) -> Modifier = { Modifier },
    optionLeadingIcon: (option: T, selected: Boolean) -> (@Composable () -> Unit)? = { _, _ -> null },
    optionContentDescription: (T) -> String? = { null },
    optionStateDescription: (T) -> String? = { null },
    horizontalSpacing: Dp = LocalLinkpointLook.current.densityTokens.listSpacing,
    verticalSpacing: Dp = LocalLinkpointLook.current.densityTokens.microSpacing,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(horizontalSpacing),
    itemVerticalAlignment: Alignment.Vertical = Alignment.Top,
    fillMaxWidth: Boolean = true,
) {
    ThemedFlowActionRow(
        modifier = modifier.selectableGroup(),
        horizontalSpacing = horizontalSpacing,
        verticalSpacing = verticalSpacing,
        horizontalArrangement = horizontalArrangement,
        itemVerticalAlignment = itemVerticalAlignment,
        fillMaxWidth = fillMaxWidth,
    ) {
        options.forEach { option ->
            val selected = isSelected(option)
            ThemedChip(
                selected = selected,
                enabled = enabled && optionEnabled(option),
                role = Role.RadioButton,
                contentDescription = optionContentDescription(option),
                stateDescription = optionStateDescription(option),
                onClick = { onSelect(option) },
                leadingIcon = optionLeadingIcon(option, selected),
                label = { optionLabel(option) },
                modifier = Modifier
                    .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
                    .then(optionModifier(option)),
            )
        }
    }
}
