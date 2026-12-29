package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SectionTitleLeadingIndicator
import app.linkpoint.viewer.theme.subtleContainerTint

/**
 * Resolves the header surface shape for [ThemedAccordionSection] from [look].
 * Returns `null` under [CardStyle.QUIET] (`LayoutPacks.PRESS`) and [CardStyle.RULE]
 * (`LayoutPacks.RULE_RAIL`) so [ThemedSurface] uses the look-derived card shape (`RectangleShape`)
 * instead of a hardcoded rounded shape, while preserving [fallbackShape] for all other packs.
 */
internal fun resolveThemedAccordionHeaderShape(
    look: ResolvedLook,
    fallbackShape: Shape,
): Shape? = if (look.look.card == CardStyle.QUIET || look.look.card == CardStyle.RULE) {
    null
} else {
    fallbackShape
}

/**
 * Resolves the header fill for [ThemedAccordionSection].
 * Danger sections preserve the subtle error container tint; non-danger borderless [CardStyle.TONAL]
 * headers step up to [ColorScheme.surfaceContainerHighest] so they separate cleanly from
 * `surfaceContainerHigh` tonal panels and bottom sheets, while non-tonal packs keep
 * [ColorScheme.surfaceContainerHigh].
 */
internal fun resolveThemedAccordionHeaderContainerColor(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    isDanger: Boolean,
    highContrast: Boolean = look.highContrast,
): Color = when {
    isDanger -> colorScheme.subtleContainerTint(
        tone = ContainerTone.ERROR,
        highContrast = highContrast,
    )

    look.look.card == CardStyle.TONAL -> colorScheme.surfaceContainerHighest

    else -> colorScheme.surfaceContainerHigh
}

internal data class ThemedAccordionBadgeColors(
    val containerColor: Color,
    val contentColor: Color,
)

/**
 * Resolves the count badge container and text colors for [ThemedAccordionSection].
 * Under [CardStyle.TONAL], non-danger badges use [ColorScheme.secondaryContainer] /
 * [ColorScheme.onSecondaryContainer] so they remain visually distinct against the
 * `surfaceContainerHighest` header fill across every palette; non-tonal packs keep
 * [ColorScheme.surfaceContainerHighest] and danger badges preserve `errorContainer`.
 */
internal fun resolveThemedAccordionCountBadgeColors(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    isDanger: Boolean,
): ThemedAccordionBadgeColors = when {
    isDanger -> ThemedAccordionBadgeColors(
        containerColor = colorScheme.errorContainer,
        contentColor = colorScheme.onErrorContainer,
    )

    look.look.card == CardStyle.TONAL -> ThemedAccordionBadgeColors(
        containerColor = colorScheme.secondaryContainer,
        contentColor = colorScheme.onSecondaryContainer,
    )

    else -> ThemedAccordionBadgeColors(
        containerColor = colorScheme.surfaceContainerHighest,
        contentColor = colorScheme.onSurfaceVariant,
    )
}

/**
 * Shared accessible collapsible accordion section used across `WorldActionSheet`,
 * `WorldToolsMenuSheet`, `PhototoolsDrawer`, and `QuickPrefsDrawer`.
 *
 * Built on [ThemedExpandableRow] so TalkBack announces localized expanded/collapsed states
 * via `linkpointExpandableSemantics` (WCAG 2.2 SC 4.1.2), keyboard/D-pad focus rings render
 * cleanly, and touch targets meet the `48.dp` minimum height requirement.
 */
@Composable
fun ThemedAccordionSection(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    containerModifier: Modifier = Modifier,
    icon: ImageVector? = null,
    summary: String? = null,
    count: Int? = null,
    activeCount: Int = 0,
    hasActiveOverride: Boolean = false,
    activeBadgeText: String? = null,
    activeBadgeTestTag: String? = null,
    countBadgeTestTag: String? = null,
    isDanger: Boolean = false,
    expandedStateLabel: String = stringResource(R.string.a11y_state_expanded),
    collapsedStateLabel: String = stringResource(R.string.a11y_state_collapsed),
    headerAccessory: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val screenPadding = LocalLinkpointDensity.current.screenPadding
    val rowVerticalPadding = LocalLinkpointDensity.current.rowVerticalPadding
    val headerBg = resolveThemedAccordionHeaderContainerColor(
        look = look,
        colorScheme = cs,
        isDanger = isDanger,
        highContrast = LocalHighContrastEnabled.current,
    )
    val countBadgeColors = resolveThemedAccordionCountBadgeColors(
        look = look,
        colorScheme = cs,
        isDanger = isDanger,
    )
    val headerBorder = if (isDanger) cs.error else cs.outlineVariant
    val accentTint = if (isDanger) cs.error else cs.primary
    val titleColor = if (isDanger) cs.error else cs.onSurface
    val isLcarsPillCap = look.sectionTitleChrome.leadingIndicator == SectionTitleLeadingIndicator.LCARS_PILL_CAP
    val titleStyle = if (isLcarsPillCap) {
        MaterialTheme.typography.titleSmall.copy(
            letterSpacing = look.headerLetterSpacing.sp,
        )
    } else {
        MaterialTheme.typography.titleSmall
    }
    val showActiveBadge = hasActiveOverride || activeCount > 0
    val resolvedActiveBadgeText = activeBadgeText ?: if (activeCount > 0) {
        activeCount.toString()
    } else {
        stringResource(R.string.world_accordion_active_badge)
    }

    Column(
        modifier = containerModifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
    ) {
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            containerColor = headerBg,
            shape = resolveThemedAccordionHeaderShape(
                look = look,
                fallbackShape = look.tileShape,
            ),
            borderColor = headerBorder,
            modifier = Modifier.fillMaxWidth(),
        ) {
            ThemedExpandableRow(
                expanded = expanded,
                onClick = onToggle,
                role = Role.Button,
                expandedStateLabel = expandedStateLabel,
                collapsedStateLabel = collapsedStateLabel,
                contentPadding = PaddingValues(horizontal = screenPadding, vertical = rowVerticalPadding),
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                verticalAlignment = Alignment.CenterVertically,
                modifier = modifier,
            ) {
                if (isLcarsPillCap) {
                    val lcars = look.lcars
                    LcarsPillCap(
                        color = accentTint,
                        width = lcars.sectionCapWidth,
                        height = lcars.sectionCapHeight,
                        shape = lcars.pillShape,
                        modifier = Modifier.testTag("themed_accordion_lcars_pill_cap"),
                    )
                }
                if (icon != null) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accentTint,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                ) {
                    Text(
                        text = title,
                        style = titleStyle,
                        fontWeight = FontWeight.SemiBold,
                        color = titleColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!summary.isNullOrBlank()) {
                        Text(
                            text = summary,
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                headerAccessory?.invoke(this)
                if (showActiveBadge) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        containerColor = if (isDanger) cs.errorContainer else cs.primaryContainer,
                        shape = look.badgeShape,
                        modifier = activeBadgeTestTag?.let { Modifier.testTag(it) } ?: Modifier,
                    ) {
                        Text(
                            text = resolvedActiveBadgeText,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isDanger) cs.onErrorContainer else cs.onPrimaryContainer,
                            modifier = Modifier.padding(
                                horizontal = density.compactSpacing,
                                vertical = density.microSpacing,
                            ),
                        )
                    }
                }
                if (count != null && count > 0) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        containerColor = countBadgeColors.containerColor,
                        shape = look.badgeShape,
                        modifier = countBadgeTestTag?.let { Modifier.testTag(it) } ?: Modifier,
                    ) {
                        Text(
                            text = count.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = countBadgeColors.contentColor,
                            modifier = Modifier.padding(
                                horizontal = density.compactSpacing,
                                vertical = density.microSpacing,
                            ),
                        )
                    }
                }
                Icon(
                    imageVector = if (expanded) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ExpandMore,
                    contentDescription = null,
                    tint = if (isDanger) cs.error else cs.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        if (expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = density.compactSpacing),
                verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
                content = content,
            )
        }
    }
}
