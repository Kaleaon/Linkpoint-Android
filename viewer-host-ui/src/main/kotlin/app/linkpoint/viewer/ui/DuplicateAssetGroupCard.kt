package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import app.linkpoint.viewer.data.DuplicateAssetGroup
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.linkpointHeading
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
internal fun DuplicateAssetGroupCard(
    group: DuplicateAssetGroup,
    selectedIds: Set<UUID>,
    onToggleCopy: (UUID) -> Unit,
) {
    val density = LocalLinkpointDensity.current
    val selectedInGroup = group.copies.count { it.item.id in selectedIds }
    val unselectedInGroup = group.copies.size - selectedInGroup

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("inventory_hygiene_dup_group_${group.assetId}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = density.compactSpacing),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = LocaleFormatters.isolateBidi(group.displayName),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.linkpointHeading(),
                    )
                    Text(
                        text = stringResource(
                            UiComponentsR.string.inventory_hygiene_dup_group_subtitle,
                            assetTypeDisplayName(group.assetType),
                            pluralStringResource(
                                UiComponentsR.plurals.inventory_hygiene_copy_count,
                                group.copyCount,
                                group.copyCount,
                            ),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                    )
                }
                if (selectedInGroup > 0) {
                    Text(
                        text = pluralStringResource(
                            UiComponentsR.plurals.inventory_hygiene_surplus_selected,
                            selectedInGroup,
                            selectedInGroup,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.primary,
                        modifier = Modifier
                            .padding(start = density.compactSpacing)
                            .testTag("inventory_hygiene_dup_selected_count_${group.assetId}"),
                    )
                }
            }
            group.copies.forEach { copy ->
                ThemedHorizontalDivider()
                val isSelected = copy.item.id in selectedIds
                val isLastUnselected = !isSelected && unselectedInGroup <= 1
                DuplicateCopyRow(
                    copy = copy,
                    selected = isSelected,
                    canSelect = !isLastUnselected,
                    onToggle = { onToggleCopy(copy.item.id) },
                )
            }
        }
    }
}
