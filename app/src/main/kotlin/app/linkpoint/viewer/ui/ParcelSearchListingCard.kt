package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.ParcelCategory
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.audioClickable

@Composable
internal fun ParcelSearchListingCard(
    host: ViewerHost,
    draft: ParcelEditDraft,
    canManage: Boolean,
    onDraftChange: (ParcelEditDraft) -> Unit,
    onChooseSnapshot: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var categoryMenuExpanded by remember { mutableStateOf(false) }
    val showDirectory = (draft.flags and ParcelFlags.SHOW_DIRECTORY) != 0L

    ThemedSurface(
        shape = MaterialTheme.shapes.medium,
        containerColor = cs.surfaceContainerLow,
        modifier =
        Modifier
            .fillMaxWidth()
            .testTag("parcel_search_listing_card"),
    ) {
        Column(
            modifier =
            Modifier
                .fillMaxWidth()
                .padding(LocalLinkpointDensity.current.cardPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedSectionTitle(stringResource(R.string.settings_parcel_admin_search_listing_title))
            ThemedSwitchRow(
                title = stringResource(R.string.settings_parcel_admin_search_show_directory),
                checked = showDirectory,
                onCheckedChange = { on ->
                    if (canManage) {
                        val nextFlags =
                            if (on) {
                                draft.flags or ParcelFlags.SHOW_DIRECTORY
                            } else {
                                draft.flags and ParcelFlags.SHOW_DIRECTORY.inv()
                            }
                        onDraftChange(draft.withFlags(nextFlags))
                    }
                },
                enabled = canManage,
                modifier = Modifier.testTag("parcel_search_show_directory_switch"),
            )
            Box(modifier = Modifier.fillMaxWidth()) {
                ThemedSurface(
                    shape = MaterialTheme.shapes.small,
                    containerColor = cs.surfaceContainerLowest,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .audioClickable(
                            enabled = canManage,
                            role = Role.DropdownList,
                            onClick = { categoryMenuExpanded = true },
                        )
                        .testTag("parcel_search_category_dropdown"),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.settings_parcel_admin_search_category),
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                            )
                            Text(
                                text = stringResource(draft.searchCategory.labelRes()),
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (canManage) cs.onSurface else cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Icon(
                            imageVector = LinkpointIcons.Nav.ChevronDown,
                            contentDescription = null,
                            tint = cs.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                ThemedDropdownMenu(
                    expanded = categoryMenuExpanded,
                    onDismissRequest = { categoryMenuExpanded = false },
                ) {
                    for (category in ParcelCategory.entries) {
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(category.labelRes())) },
                            onClick = {
                                categoryMenuExpanded = false
                                if (canManage) {
                                    onDraftChange(draft.withSearchCategory(category))
                                }
                            },
                            modifier = Modifier.testTag("parcel_search_category_option_${category.code}"),
                        )
                    }
                }
            }
            ParcelTextureSelectorRow(
                host = host,
                label = stringResource(R.string.settings_parcel_admin_search_snapshot),
                textureId = draft.snapshotId,
                canManage = canManage,
                chooseTag = "parcel_search_snapshot_choose",
                clearTag = "parcel_search_snapshot_clear",
                valueTag = "parcel_search_snapshot_value",
                onChoose = onChooseSnapshot,
                onClear = {
                    if (canManage) {
                        onDraftChange(draft.withSnapshotId(null))
                    }
                },
            )
        }
    }
}
