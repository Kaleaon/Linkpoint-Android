package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SectionTitleLeadingIndicator
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.themedSubtleContainerTint

/**
 * Resolves the border for [ThemedAccordionSection] headers from [look].
 * Omits the border under borderless [CardStyle.TONAL] packs (`M3_EXPRESSIVE`, where
 * [ResolvedLook.cardBorder] is `null`, relying on tonal container fills and error tints for
 * danger states), and omits the caller border for non-danger headers under
 * [SurfaceTreatment.FROSTED] or [CardStyle.SOFT] packs so [ThemedSurface] routes them to its
 * frosted inset rim or soft card default border. Preserves [ResolvedLook.borderStroke] with
 * [borderColor] for danger headers and non-frosted, non-soft packs.
 */
internal fun resolveThemedAccordionBorder(
    look: ResolvedLook,
    borderColor: Color,
    isDanger: Boolean = false,
): BorderStroke? = when {
    look.look.card == CardStyle.TONAL && look.cardBorder == null -> null
    !isDanger && (look.surfaceTreatment == SurfaceTreatment.FROSTED || look.look.card == CardStyle.SOFT) -> null
    else -> look.borderStroke(color = borderColor)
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
    val headerBg = if (isDanger) cs.themedSubtleContainerTint(ContainerTone.ERROR) else cs.surfaceContainerHigh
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
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        ThemedSurface(
            containerColor = headerBg,
            border = resolveThemedAccordionBorder(
                look = look,
                borderColor = headerBorder,
                isDanger = isDanger,
            ),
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
                        containerColor = if (isDanger) cs.errorContainer else cs.surfaceContainerHighest,
                        modifier = countBadgeTestTag?.let { Modifier.testTag(it) } ?: Modifier,
                    ) {
                        Text(
                            text = count.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isDanger) cs.onErrorContainer else cs.onSurfaceVariant,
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
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                content = content,
            )
        }
    }
}
