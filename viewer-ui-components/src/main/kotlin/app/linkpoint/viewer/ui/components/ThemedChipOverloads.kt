package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook

fun resolveThemedChipFrostedRimColor(
    frostedChipSurface: FrostedControlSurfaceSpec,
    enabled: Boolean,
    isActiveVisual: Boolean,
    stateTokens: ThemedControlStateTokens,
): Color = when {
    !enabled && isActiveVisual -> stateTokens.chipDisabledSelectedBorderColor
    !enabled -> stateTokens.chipDisabledBorderColor
    else -> frostedChipSurface.rimBorderColor
}

fun Modifier.buildThemedChipFrostedModifier(
    frostedChipSurface: FrostedControlSurfaceSpec?,
    enabled: Boolean,
    isActiveVisual: Boolean,
    look: ResolvedLook,
    cs: ColorScheme,
    lp: LinkpointColors,
    layout: LayoutPack,
    stateTokens: ThemedControlStateTokens,
    resolvedShape: Shape,
): Modifier {
    if (frostedChipSurface == null) return this
    val chipRimColor = resolveThemedChipFrostedRimColor(
        frostedChipSurface = frostedChipSurface,
        enabled = enabled,
        isActiveVisual = isActiveVisual,
        stateTokens = stateTokens,
    )
    val chipCornerRadii = resolveThemedSurfaceCornerRadii(resolvedShape)
    val frostedCornerRadius = chipCornerRadii?.let { maxOf(it.topStart, it.topEnd) }
        ?: resolveThemedSurfaceUniformCornerRadius(resolvedShape)
        ?: layout.cornerSmall.coerceAtLeast(10.dp)
    val frostedBottomCornerRadius = chipCornerRadii?.let { maxOf(it.bottomStart, it.bottomEnd) }
        ?: frostedCornerRadius
    return clip(resolvedShape)
        .liquidGlassSurface(
            tint = frostedChipSurface.effectiveTint,
            accent = cs.primary,
            highlight = lp.specularHighlight,
            cornerRadius = frostedCornerRadius,
            isLight = frostedChipSurface.isLight,
            refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            glassEnabled = true,
            borderColor = chipRimColor,
            bottomCornerRadius = frostedBottomCornerRadius,
            rimWidth = look.controlBorderWidth,
            cornerRadii = chipCornerRadii,
        )
}

fun resolveThemedChipAccentLook(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    accent: Color?,
): ResolvedLook {
    if (accent == null || accent == colorScheme.primary) return look
    val calibratedContent = ColorContrast.bestOnColor(
        container = accent.copy(alpha = 1f),
        preferred = look.chipActiveContent,
        alternate = colorScheme.onSurface,
        minRatio = look.textFloor,
    )
    return look.copy(
        chipActiveContainer = accent,
        chipActiveContent = calibratedContent,
    )
}

fun Modifier.resolveThemedChipSemanticsModifier(
    contentDescription: String?,
    accessibilityLabel: String?,
    stateDescription: String?,
    role: Role?,
    checked: Boolean?,
    includeRoleAndToggleState: Boolean,
    onClickLabel: String? = null,
): Modifier {
    val effectiveCd = contentDescription ?: accessibilityLabel?.takeIf { it.isNotBlank() }
    val resolvedRole = when {
        !includeRoleAndToggleState -> null
        checked != null -> if (role == null || role == Role.Button) Role.Checkbox else role
        else -> role
    }
    val includeToggleState = includeRoleAndToggleState && checked != null
    val resolvedOnClickLabel = onClickLabel?.takeIf { it.isNotBlank() }
    if (
        effectiveCd == null &&
        stateDescription == null &&
        resolvedRole == null &&
        !includeToggleState &&
        resolvedOnClickLabel == null
    ) {
        return this
    }
    return semantics(mergeDescendants = effectiveCd != null || stateDescription != null) {
        if (effectiveCd != null) this.contentDescription = effectiveCd
        if (stateDescription != null) this.stateDescription = stateDescription
        if (resolvedRole != null) this.role = resolvedRole
        if (includeRoleAndToggleState && checked != null) {
            this.toggleableState = ToggleableState(checked)
        }
        if (resolvedOnClickLabel != null) {
            onClick(label = resolvedOnClickLabel, action = null)
        }
    }
}

fun wrapThemedChipTrailingContent(
    trailingContent: (@Composable RowScope.() -> Unit)?,
): (@Composable () -> Unit)? = trailingContent?.let { content ->
    {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            content = content,
        )
    }
}

fun resolveThemedChipDisplayLabel(
    label: String,
    isActive: Boolean,
    look: ResolvedLook,
    pack: LayoutPack,
): String = when {
    look.isCommandPromptChrome && isActive && label.isNotBlank() -> "> ${label.uppercase()}"
    pack.uppercaseHeaders -> label.uppercase()
    else -> label
}

/**
 * String-label overload of [ThemedChip] for non-HUD filter, toggle, radio, and action chips
 * inside opaque screens, sheets, drawers, and dialogs.
 *
 * Delegates directly to [ThemedChip] so chip-disabled layout packs (such as Metro) render flat,
 * borderless hairline controls while chip-enabled packs retain their full chip styling.
 */
@Composable
fun ThemedChip(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    active: Boolean = false,
    accent: Color? = null,
    role: Role? = null,
    selected: Boolean? = null,
    checked: Boolean? = null,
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
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    // Critical-action chips in narrow panes opt into 2 so the label
    // wraps instead of ellipsizing at large font scales.
    labelMaxLines: Int = 1,
) {
    val pack = LocalLinkpointLayout.current
    val resolvedLook = LocalLinkpointLook.current
    val isActive = checked ?: selected ?: active
    val displayLabel = resolveThemedChipDisplayLabel(
        label = label,
        isActive = isActive,
        look = resolvedLook,
        pack = pack,
    )
    val effectiveContentDescription = contentDescription
        ?: label.takeIf {
            resolvedLook.isCommandPromptChrome &&
                isActive &&
                accessibilityLabel.isNullOrBlank() &&
                it.isNotBlank()
        }
    val clearLabelSemantics =
        !effectiveContentDescription.isNullOrBlank() || !accessibilityLabel.isNullOrBlank()
    ThemedChip(
        onClick = onClick,
        label = {
            Text(
                text = displayLabel,
                style = LocalTextStyle.current.copy(
                    fontWeight = if (isActive) {
                        FontWeight.Bold
                    } else {
                        FontWeight.Medium
                    },
                ),
                maxLines = labelMaxLines,
                overflow = TextOverflow.Ellipsis,
                modifier = if (clearLabelSemantics) {
                    Modifier.clearAndSetSemantics {}
                } else {
                    Modifier
                },
            )
        },
        modifier = modifier.defaultMinSize(minWidth = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT),
        selected = selected,
        enabled = enabled,
        leadingIcon = leadingContent ?: icon?.let { iconVector ->
            {
                Icon(
                    imageVector = iconVector,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
            }
        },
        shape = shape,
        playInteractionSound = playInteractionSound,
        respectLookChips = respectLookChips,
        interactionSource = interactionSource,
        checked = checked,
        role = role,
        accent = accent,
        contentDescription = effectiveContentDescription,
        stateDescription = stateDescription,
        accessibilityLabel = accessibilityLabel,
        trailingContent = trailingContent,
        active = active,
        onClickLabel = onClickLabel,
        onLongClick = onLongClick,
        onLongClickLabel = onLongClickLabel,
    )
}
