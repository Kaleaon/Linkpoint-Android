package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook

/**
 * Attaches [Modifier.selectableGroup] and an optional localized [groupContentDescription] to a
 * mutually exclusive chip container such as a horizontal `LazyRow` or wrapping chip row
 * (WCAG 2.2 SC 1.3.1, Techniques ARIA17 & G115).
 */
fun Modifier.linkpointSelectableChipGroup(
    groupContentDescription: String? = null,
): Modifier {
    val grouped = selectableGroup()
    return if (groupContentDescription.isNullOrBlank()) {
        grouped
    } else {
        grouped.semantics { contentDescription = groupContentDescription }
    }
}

/**
 * Shared wrapping container for mutually exclusive single-select chips built on
 * [ThemedFlowActionRow]. Applies [Modifier.selectableGroup] and an optional localized
 * [groupContentDescription] so TalkBack announces group membership and radio selection semantics
 * (WCAG 2.2 SC 1.3.1, Techniques ARIA17 & G115).
 */
@Composable
fun ThemedSelectableChipGroup(
    modifier: Modifier = Modifier,
    groupContentDescription: String? = null,
    horizontalSpacing: Dp = LocalLinkpointLook.current.densityTokens.listSpacing,
    verticalSpacing: Dp = LocalLinkpointLook.current.densityTokens.microSpacing,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(horizontalSpacing),
    itemVerticalAlignment: Alignment.Vertical = Alignment.Top,
    fillMaxWidth: Boolean = true,
    content: @Composable FlowRowScope.() -> Unit,
) {
    ThemedFlowActionRow(
        modifier = modifier.linkpointSelectableChipGroup(groupContentDescription),
        horizontalSpacing = horizontalSpacing,
        verticalSpacing = verticalSpacing,
        horizontalArrangement = horizontalArrangement,
        itemVerticalAlignment = itemVerticalAlignment,
        fillMaxWidth = fillMaxWidth,
        content = content,
    )
}

/**
 * Shared removable tag chip built on [ThemedChip]. Renders with active visual styling
 * (`active = true`) while deliberately omitting `selected` toggle semantics (`selected = null`,
 * `role = Role.Button`) so TalkBack announces a remove button with an explicit localized
 * [removeContentDescription] and [removeActionLabel] rather than a selected filter toggle
 * (WCAG 2.2 SC 4.1.2, Techniques G10 & G135, avoiding Failure F15).
 */
@Composable
fun ThemedRemovableTagChip(
    label: String,
    removeContentDescription: String,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    removeActionLabel: String = removeContentDescription,
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    require(removeContentDescription.isNotBlank()) {
        "ThemedRemovableTagChip requires a non-blank localized removeContentDescription."
    }
    ThemedChip(
        onClick = onRemove,
        label = {
            Text(
                text = label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        modifier = modifier.defaultMinSize(minHeight = 48.dp),
        selected = null,
        enabled = enabled,
        leadingIcon = leadingIcon,
        role = Role.Button,
        contentDescription = removeContentDescription,
        trailingContent = {
            Icon(
                imageVector = LinkpointIcons.Action.Close,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
        },
        active = true,
        onClickLabel = removeActionLabel,
    )
}

/**
 * Compact overflow count badge (such as `"+2"`) built on [ThemedSurface] that requires a non-blank
 * localized [contentDescription] explaining how many additional items are hidden (WCAG 2.2
 * SC 2.4.6, Technique G131).
 */
@Composable
fun ThemedOverflowCountBadge(
    text: String,
    contentDescription: String,
    modifier: Modifier = Modifier,
    shape: Shape? = null,
    containerColor: Color? = null,
    contentColor: Color? = null,
    borderColor: Color? = null,
    useDefaultBorder: Boolean = borderColor != null,
    textStyle: TextStyle = MaterialTheme.typography.labelSmall,
    horizontalPadding: Dp = LocalLinkpointLook.current.densityTokens.microSpacing,
    verticalPadding: Dp = 2.dp,
) {
    require(contentDescription.isNotBlank()) {
        "ThemedOverflowCountBadge requires a non-blank localized contentDescription."
    }
    val cs = MaterialTheme.colorScheme
    val resolvedShape = shape ?: LocalLinkpointLook.current.badgeShape
    val resolvedContainerColor = containerColor ?: cs.surfaceContainerHigh
    val resolvedContentColor = contentColor ?: cs.onSurfaceVariant
    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        shape = resolvedShape,
        containerColor = resolvedContainerColor,
        contentColor = resolvedContentColor,
        borderColor = borderColor,
        useDefaultBorder = useDefaultBorder,
        modifier = modifier.semantics(mergeDescendants = true) {
            this.contentDescription = contentDescription
        },
    ) {
        Text(
            text = text,
            style = textStyle,
            color = LocalContentColor.current,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = horizontalPadding, vertical = verticalPadding),
        )
    }
}
