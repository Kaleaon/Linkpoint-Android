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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.DemoHygieneEntry
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedCheckbox
import app.linkpoint.viewer.ui.components.ThemedTintedBadge
import app.linkpoint.viewer.ui.components.themedAudioToggleable
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
internal fun DemoHygieneRow(
    entry: DemoHygieneEntry,
    selected: Boolean,
    onToggle: () -> Unit,
) {
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("inventory_hygiene_demo_row_${entry.id}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        val rowModifier = if (entry.isLockedFromTrash) {
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp)
        } else {
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp)
                .themedAudioToggleable(
                    value = selected,
                    role = Role.Checkbox,
                    onValueChange = { onToggle() },
                )
        }
        Row(
            modifier = rowModifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            if (entry.isLockedFromTrash) {
                Icon(
                    imageVector = LinkpointIcons.System.Locked,
                    contentDescription = stringResource(UiComponentsR.string.inventory_hygiene_locked_cd),
                    tint = contentCs.secondary,
                    modifier = Modifier.size(20.dp),
                )
            } else {
                ThemedCheckbox(
                    checked = selected,
                    onCheckedChange = null,
                )
            }
            Icon(
                imageVector = if (entry.isFolder) LinkpointIcons.Inventory.Folder else LinkpointIcons.Inventory.Object,
                contentDescription = null,
                tint = contentCs.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = LocaleFormatters.isolateBidi(entry.name),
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
                if (entry.isLockedFromTrash) {
                    val lockLabel = if (entry.isWornOrHasWornDescendant) {
                        stringResource(UiComponentsR.string.inventory_hygiene_badge_worn_protected)
                    } else {
                        stringResource(UiComponentsR.string.inventory_hygiene_badge_folder_protected)
                    }
                    ThemedTintedBadge(
                        text = lockLabel,
                        tintColor = contentCs.secondary,
                        tintAlpha = 0.15f,
                        useDefaultBorder = true,
                    )
                }
            }
        }
    }
}
