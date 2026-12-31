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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.DuplicateAssetCopy
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedCheckbox
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedTintedBadge
import app.linkpoint.viewer.ui.components.themedAudioToggleable
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
internal fun DuplicateCopyRow(
    copy: DuplicateAssetCopy,
    selected: Boolean,
    canSelect: Boolean,
    onToggle: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current

    val rowModifier = if (copy.isLockedFromTrash) {
        Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .padding(vertical = density.compactSpacing)
            .testTag("inventory_hygiene_dup_copy_locked_${copy.item.id}")
    } else {
        Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .themedAudioToggleable(
                value = selected,
                enabled = canSelect,
                role = Role.Checkbox,
                onValueChange = { onToggle() },
            )
            .padding(vertical = density.compactSpacing)
            .testTag("inventory_hygiene_dup_copy_${copy.item.id}")
    }

    Row(
        modifier = rowModifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        if (copy.isLockedFromTrash) {
            Icon(
                imageVector = LinkpointIcons.System.Locked,
                contentDescription = stringResource(UiComponentsR.string.inventory_hygiene_locked_cd),
                tint = cs.secondary,
                modifier = Modifier.size(20.dp),
            )
        } else {
            ThemedCheckbox(
                checked = selected,
                onCheckedChange = null,
                enabled = canSelect,
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            Text(
                text = LocaleFormatters.isolateBidi(copy.folderBreadcrumb),
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            when {
                copy.isLockedFromTrash -> {
                    val lockLabel = when {
                        copy.isWorn -> stringResource(UiComponentsR.string.inventory_hygiene_badge_worn_protected)
                        !copy.canCopy -> stringResource(UiComponentsR.string.inventory_hygiene_badge_no_copy_protected)
                        else -> stringResource(UiComponentsR.string.inventory_hygiene_badge_folder_protected)
                    }
                    ThemedTintedBadge(
                        text = lockLabel,
                        tintColor = cs.secondary,
                        tintAlpha = 0.15f,
                        useDefaultBorder = true,
                    )
                }

                copy.isRecommendedKeep -> {
                    val keepLabel = when {
                        copy.outfitLinkCount > 0 -> pluralStringResource(
                            UiComponentsR.plurals.inventory_hygiene_keep_outfit_links,
                            copy.outfitLinkCount,
                            copy.outfitLinkCount,
                        )

                        copy.reverseLinkCount > 0 -> pluralStringResource(
                            UiComponentsR.plurals.inventory_hygiene_keep_links,
                            copy.reverseLinkCount,
                            copy.reverseLinkCount,
                        )

                        else -> stringResource(UiComponentsR.string.inventory_hygiene_badge_keep)
                    }
                    ThemedSurface(
                        shape = look.badgeShape,
                        containerColor = cs.primaryContainer,
                    ) {
                        Text(
                            text = keepLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onPrimaryContainer,
                            modifier = Modifier.padding(
                                horizontal = density.textButtonHorizontalPadding,
                                vertical = 2.dp,
                            ),
                        )
                    }
                }

                else -> {
                    Text(
                        text = pluralStringResource(
                            UiComponentsR.plurals.inventory_hygiene_copy_links_meta,
                            copy.reverseLinkCount,
                            copy.reverseLinkCount,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
