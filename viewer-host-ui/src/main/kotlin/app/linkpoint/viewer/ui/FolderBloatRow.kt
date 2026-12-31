package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.FolderBloatEntry
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
internal fun FolderBloatRow(
    rank: Int,
    entry: FolderBloatEntry,
    onClick: () -> Unit,
) {
    val density = LocalLinkpointDensity.current

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("inventory_hygiene_bloat_row_${entry.folder.id}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp)
                .themedAudioClickable(role = Role.Button, onClick = onClick),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = stringResource(UiComponentsR.string.inventory_hygiene_bloat_rank, rank),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = contentCs.primary,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = LocaleFormatters.isolateBidi(entry.folder.name),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = contentCs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = LocaleFormatters.isolateBidi(entry.folderBreadcrumb),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(
                        UiComponentsR.string.inventory_hygiene_bloat_counts,
                        pluralStringResource(
                            UiComponentsR.plurals.inventory_hygiene_item_count,
                            entry.totalDescendantItemCount,
                            entry.totalDescendantItemCount,
                        ),
                        pluralStringResource(
                            UiComponentsR.plurals.inventory_hygiene_subfolder_count,
                            entry.totalDescendantFolderCount,
                            entry.totalDescendantFolderCount,
                        ),
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.onSurfaceVariant,
                )
            }
            Icon(
                imageVector = LinkpointIcons.Nav.ChevronRight,
                contentDescription = null,
                tint = contentCs.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
