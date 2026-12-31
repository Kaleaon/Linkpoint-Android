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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.inventory.BrokenLinkEntry
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedCheckbox
import app.linkpoint.viewer.ui.components.ThemedEntityIconButton
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
internal fun BrokenLinkHygieneRow(
    entry: BrokenLinkEntry,
    selected: Boolean,
    onToggle: () -> Unit,
    onJump: () -> Unit,
) {
    val density = LocalLinkpointDensity.current

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("inventory_hygiene_broken_row_${entry.linkItem.id}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            if (entry.isDeletableInBulk) {
                val selectLabel = stringResource(ViewerResourceBridge.stringResByName("settings_parcel_bounds_select_mode", "Select"))
                val checkboxContentDescription = AccessibleControlsDefaults.formatEntityActionLabel(
                    action = selectLabel,
                    entity = entry.linkItem.name,
                    fallbackEntity = entry.folderBreadcrumb,
                )
                ThemedCheckbox(
                    checked = selected,
                    onCheckedChange = { onToggle() },
                    modifier = Modifier.semantics {
                        contentDescription = checkboxContentDescription
                    },
                )
            } else {
                Icon(
                    imageVector = LinkpointIcons.System.Locked,
                    contentDescription = stringResource(UiComponentsR.string.inventory_hygiene_locked_cd),
                    tint = contentCs.secondary,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = LocaleFormatters.isolateBidi(entry.linkItem.name),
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
                    text = brokenLinkReasonLabel(entry.reason),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.secondary,
                )
            }
            ThemedEntityIconButton(
                icon = LinkpointIcons.Nav.ChevronRight,
                actionLabel = stringResource(UiComponentsR.string.inventory_hygiene_jump_to_item_cd),
                entityName = entry.linkItem.name,
                fallbackEntity = entry.folderBreadcrumb,
                onClick = onJump,
                tint = contentCs.onSurfaceVariant,
                modifier = Modifier.testTag("inventory_hygiene_broken_jump_${entry.linkItem.id}"),
            )
        }
    }
}
