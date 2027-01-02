package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.model.ParcelCategory
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedDropdownSelector
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
fun ParcelSearchListingCard(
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
            ThemedSectionTitle(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_search_listing_title))
            ThemedSwitchRow(
                title = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_search_show_directory),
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
            ThemedDropdownSelector(
                label = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_search_category),
                selectedValue = stringResource(draft.searchCategory.labelRes()),
                expanded = categoryMenuExpanded,
                onExpandedChange = { categoryMenuExpanded = it },
                enabled = canManage,
                showLabel = true,
                modifier = Modifier.testTag("parcel_search_category_dropdown"),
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
                        selected = category == draft.searchCategory,
                        modifier = Modifier.testTag("parcel_search_category_option_${category.code}"),
                    )
                }
            }
            ParcelTextureSelectorRow(
                host = host,
                label = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_search_snapshot),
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
