package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
internal fun EepTexturePickerRow(
    slotLabel: String,
    currentLabel: String,
    icon: ImageVector,
    tagPrefix: String,
    enabled: Boolean,
    onPick: () -> Unit,
    onReset: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    ThemedAccordionBodyContainer(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .testTag(tagPrefix),
        enabled = enabled,
        containerColor = cs.surfaceContainerLow,
        boxedContentPadding = density.rowContentPadding,
    ) { contentPadding ->
        val rowCs = MaterialTheme.colorScheme
        AdaptiveContentActionRow(
            modifier = Modifier.padding(contentPadding),
            horizontalSpacing = density.listSpacing,
            verticalSpacing = density.compactSpacing,
            content = {
                ThemedSurface(
                    role = ThemedSurfaceRole.TILE,
                    modifier = Modifier.size(36.dp),
                    enabled = enabled,
                    containerColor = rowCs.surfaceContainerHighest,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                Spacer(Modifier.width(density.listSpacing))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                ) {
                    Text(
                        text = slotLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = rowCs.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = currentLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = rowCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("${tagPrefix}_value"),
                    )
                }
            },
            actions = {
                ThemedButton(
                    onClick = onPick,
                    enabled = enabled,
                    variant = ThemedButtonVariant.OUTLINED,
                    contentPadding = density.textButtonContentPadding,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("${tagPrefix}_pick"),
                ) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.world_eep_texture_pick),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ThemedIconButton(
                    onClick = onReset,
                    enabled = enabled,
                    modifier = Modifier.testTag("${tagPrefix}_reset"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Restart,
                        contentDescription = stringResource(
                            FeatureWorldToolsR.string.world_eep_texture_reset_cd,
                            slotLabel,
                        ),
                        modifier = Modifier.size(18.dp),
                    )
                }
            },
        )
    }
}
