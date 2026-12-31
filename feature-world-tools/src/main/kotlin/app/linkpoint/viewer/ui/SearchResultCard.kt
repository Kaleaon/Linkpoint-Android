package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.EntityActionButtonStyle
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedEntityActionButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.resolveThemedCardHorizontalPadding
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
fun SearchResultCard(
    title: String,
    subtitle: String,
    actionLabel: String?,
    onAction: () -> Unit,
    isLoading: Boolean = false,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
    secondaryIsLoading: Boolean = false,
    secondaryEnabled: Boolean = true,
    secondaryActionTestTag: String? = null,
    badges: (@Composable FlowRowScope.() -> Unit)? = null,
) {
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("grid_search_result_card"),
        contentPadding = PaddingValues(
            horizontal = resolveThemedCardHorizontalPadding(
                look = look,
                defaultHorizontal = density.cardPadding,
            ),
            vertical = density.rowVerticalPadding,
        ),
    ) {
        AdaptiveContentActionRow(
            horizontalSpacing = density.listSpacing,
            verticalSpacing = density.listSpacing,
            content = {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                ) {
                    Text(title, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (badges != null) {
                        ThemedFlowActionRow(
                            horizontalSpacing = density.microSpacing,
                            verticalSpacing = density.microSpacing,
                            itemVerticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(top = density.microSpacing),
                            content = badges,
                        )
                    }
                }
            },
            actions = {
                if (actionLabel != null) {
                    if (isLoading) {
                        ThemedButton(
                            onClick = {},
                            enabled = false,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .linkpointPoliteStatus()
                                .testTag("grid_search_result_loading"),
                        ) {
                            CrystalLoader(
                                size = 16.dp,
                                variant = CrystalLoaderVariant.Inline,
                                contentDescription = null,
                            )
                            Spacer(Modifier.width(density.compactSpacing))
                            Text(
                                text = stringResource(FeatureWorldToolsR.string.commerce_grid_search_loading),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        ThemedEntityActionButton(
                            actionLabel = actionLabel,
                            entityName = title,
                            onClick = onAction,
                            style = EntityActionButtonStyle.OUTLINED,
                        )
                    }
                }
                if (secondaryActionLabel != null && onSecondaryAction != null) {
                    if (secondaryIsLoading) {
                        ThemedButton(
                            onClick = {},
                            enabled = false,
                            variant = ThemedButtonVariant.TONAL,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .linkpointPoliteStatus()
                                .testTag("grid_search_result_loading"),
                        ) {
                            CrystalLoader(
                                size = 16.dp,
                                variant = CrystalLoaderVariant.Inline,
                                contentDescription = null,
                            )
                            Spacer(Modifier.width(density.compactSpacing))
                            Text(
                                text = stringResource(FeatureWorldToolsR.string.commerce_grid_search_loading),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        ThemedEntityActionButton(
                            actionLabel = secondaryActionLabel,
                            entityName = title,
                            onClick = onSecondaryAction,
                            modifier = if (secondaryActionTestTag != null) {
                                Modifier.testTag(secondaryActionTestTag)
                            } else {
                                Modifier
                            },
                            style = EntityActionButtonStyle.TONAL,
                            enabled = secondaryEnabled,
                        )
                    }
                }
            },
        )
    }
}
