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
import app.linkpoint.viewer.data.EmptyFolderEntry
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedCheckbox
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.themedAudioToggleable
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
internal fun HygieneCrawlBlockedCard(
    isConnected: Boolean,
    isCrawling: Boolean,
    onScanRemainingFolders: () -> Unit,
) {
    val density = LocalLinkpointDensity.current

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("inventory_hygiene_empty_blocked_notice"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = stringResource(UiComponentsR.string.inventory_hygiene_empty_crawl_blocked_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = contentCs.onSurface,
                modifier = Modifier.linkpointHeading(),
            )
            Text(
                text = stringResource(UiComponentsR.string.inventory_hygiene_empty_crawl_blocked_body),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
            )
            ThemedButton(
                onClick = onScanRemainingFolders,
                enabled = isConnected && !isCrawling,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_hygiene_empty_blocked_scan_btn"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("link_manager_scan_remaining_folders", "Scan Remaining Folders")))
            }
        }
    }
}

@Composable
internal fun EmptyFolderHygieneRow(
    entry: EmptyFolderEntry,
    selected: Boolean,
    onToggle: () -> Unit,
) {
    val density = LocalLinkpointDensity.current

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("inventory_hygiene_empty_row_${entry.folder.id}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp)
                .themedAudioToggleable(
                    value = selected,
                    role = Role.Checkbox,
                    onValueChange = { onToggle() },
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            ThemedCheckbox(
                checked = selected,
                onCheckedChange = null,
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
                if (entry.nestedEmptyChildCount > 0) {
                    Text(
                        text = pluralStringResource(
                            UiComponentsR.plurals.inventory_hygiene_nested_empty_children,
                            entry.nestedEmptyChildCount,
                            entry.nestedEmptyChildCount,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.primary,
                    )
                }
            }
        }
    }
}

@Composable
internal fun HygieneEmptyState(
    message: String,
    testTag: String,
) {
    val density = LocalLinkpointDensity.current

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Icon(
                imageVector = LinkpointIcons.Status.CheckCircle,
                contentDescription = null,
                tint = contentCs.primary,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = contentCs.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
        }
    }
}
