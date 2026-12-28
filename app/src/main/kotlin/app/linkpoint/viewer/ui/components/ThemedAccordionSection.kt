package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint

/**
 * Shared accessible collapsible accordion section modeled on `WorldActionAccordionSection`.
 *
 * Renders a 48dp minimum touch target header with `stateDescription` semantics (Expanded /
 * Collapsed), an optional leading icon, optional [summary] or [count] metadata, and an
 * expand/collapse chevron.
 */
@Composable
fun ThemedAccordionSection(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    summary: String? = null,
    count: Int? = null,
    isDanger: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val expandedStateDesc = stringResource(R.string.world_action_accordion_expanded)
    val collapsedStateDesc = stringResource(R.string.world_action_accordion_collapsed)
    val headerBg = if (isDanger) cs.themedSubtleContainerTint(ContainerTone.ERROR) else cs.surfaceContainerHigh
    val headerBorderColor = if (isDanger) cs.error else cs.outlineVariant
    val headerBorder = if (look.look.card == CardStyle.TONAL && look.cardBorder == null) {
        null
    } else {
        look.borderStroke(color = headerBorderColor)
    }
    val accentTint = if (isDanger) cs.error else cs.primary
    val titleColor = if (isDanger) cs.error else cs.onSurface

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
    ) {
        ThemedClickableSurface(
            onClick = onToggle,
            color = headerBg,
            shape = MaterialTheme.shapes.small,
            border = headerBorder,
            modifier = modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .semantics {
                    stateDescription = if (expanded) expandedStateDesc else collapsedStateDesc
                },
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = density.screenPadding, vertical = density.rowVerticalPadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
            ) {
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
                    verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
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
                if (count != null && count > 0) {
                    ThemedSurface(
                        containerColor = if (isDanger) cs.errorContainer else cs.surfaceContainerHighest,
                        shape = MaterialTheme.shapes.extraSmall,
                    ) {
                        Text(
                            text = count.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isDanger) cs.onErrorContainer else cs.onSurfaceVariant,
                            modifier = Modifier.padding(
                                horizontal = look.densityTokens.compactSpacing,
                                vertical = look.densityTokens.microSpacing,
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
                    .padding(
                        horizontal = look.densityTokens.compactSpacing,
                        vertical = look.densityTokens.microSpacing,
                    ),
                verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                content = content,
            )
        }
    }
}
