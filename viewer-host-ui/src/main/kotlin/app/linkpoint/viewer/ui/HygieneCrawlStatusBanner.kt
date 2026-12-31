package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
internal fun HygieneCrawlStatusBanner(
    isCrawlComplete: Boolean,
    isCrawling: Boolean,
    loadedFolders: Int,
    totalFolders: Int,
    isConnected: Boolean,
    onScanRemainingFolders: () -> Unit,
    findingsCount: Int? = null,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current

    ThemedSurface(
        role = ThemedSurfaceRole.PANEL,
        shape = look.cardShape,
        containerColor = cs.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = density.listSpacing)
            .testTag("inventory_hygiene_crawl_banner"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        if (isCrawlComplete) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .linkpointPoliteStatus()
                    .padding(horizontal = density.cardPadding, vertical = density.compactSpacing),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Status.CheckCircle,
                    contentDescription = null,
                    tint = contentCs.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = pluralStringResource(
                        UiComponentsR.plurals.inventory_hygiene_folders_scanned,
                        totalFolders,
                        totalFolders,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (findingsCount != null) {
                    HygieneFindingsBadge(findingsCount = findingsCount)
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(density.cardPadding),
                verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                Row(
                    modifier = Modifier.linkpointPoliteStatus(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Status.Warning,
                        contentDescription = null,
                        tint = contentCs.secondary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = pluralStringResource(
                            UiComponentsR.plurals.inventory_hygiene_crawl_incomplete_progress,
                            totalFolders,
                            loadedFolders,
                            totalFolders,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    if (findingsCount != null) {
                        HygieneFindingsBadge(findingsCount = findingsCount)
                    }
                }
                ThemedButton(
                    onClick = onScanRemainingFolders,
                    enabled = isConnected && !isCrawling,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("inventory_hygiene_scan_remaining_btn"),
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("link_manager_scan_remaining_folders")))
                }
            }
        }
    }
}
