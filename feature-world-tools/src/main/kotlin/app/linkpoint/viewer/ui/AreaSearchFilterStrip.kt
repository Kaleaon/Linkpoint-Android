package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun AreaSearchFilterStrip(
    isAllPrimarySelected: Boolean,
    onlyScripted: Boolean,
    filterDraft: AreaSearchFilterDraft,
    activeFilterCount: Int,
    selectMode: Boolean,
    controlExtraSpacing: Dp,
    onSelectAllPrimary: () -> Unit,
    onToggleScripted: () -> Unit,
    onToggleMine: () -> Unit,
    onTogglePhysical: () -> Unit,
    onTogglePhantom: () -> Unit,
    onToggleTemporary: () -> Unit,
    onOpenFilterSheet: () -> Unit,
    onToggleSelectMode: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    FocusableHorizontalStrip(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = controlExtraSpacing)
            .testTag("area_search_filter_row"),
        horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ThemedChip(
            selected = isAllPrimarySelected,
            onClick = onSelectAllPrimary,
            label = { Text(stringResource(FeatureWorldToolsR.string.world_area_search_filter_all)) },
            modifier = Modifier
                .stripFocusableItem()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("area_filter_all"),
        )
        ThemedChip(
            selected = onlyScripted,
            onClick = onToggleScripted,
            label = { Text(stringResource(FeatureWorldToolsR.string.world_area_search_scripted)) },
            modifier = Modifier
                .stripFocusableItem()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("area_filter_scripted"),
        )
        ThemedChip(
            selected = filterDraft.onlyMine,
            onClick = onToggleMine,
            label = { Text(stringResource(FeatureWorldToolsR.string.world_area_search_filter_mine)) },
            modifier = Modifier
                .stripFocusableItem()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("area_filter_mine"),
        )
        ThemedChip(
            selected = filterDraft.onlyPhysical,
            onClick = onTogglePhysical,
            label = { Text(stringResource(FeatureWorldToolsR.string.world_build_studio_flag_physical)) },
            modifier = Modifier
                .stripFocusableItem()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("area_filter_physical"),
        )
        ThemedChip(
            selected = filterDraft.onlyPhantom,
            onClick = onTogglePhantom,
            label = { Text(stringResource(FeatureWorldToolsR.string.world_build_studio_flag_phantom)) },
            modifier = Modifier
                .stripFocusableItem()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("area_filter_phantom"),
        )
        ThemedChip(
            selected = filterDraft.onlyTemporary,
            onClick = onToggleTemporary,
            label = { Text(stringResource(FeatureWorldToolsR.string.world_area_search_filter_temp)) },
            modifier = Modifier
                .stripFocusableItem()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("area_filter_temp"),
        )
        ThemedChip(
            selected = activeFilterCount > 0,
            onClick = onOpenFilterSheet,
            leadingIcon = {
                Icon(
                    imageVector = LinkpointIcons.Action.FilterList,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            },
            label = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Text(stringResource(UiComponentsR.string.commerce_grid_search_filters))
                    if (activeFilterCount > 0) {
                        ThemedSurface(
                            shape = LocalLinkpointLook.current.tileShape,
                            containerColor = cs.primary,
                            modifier = Modifier.testTag("area_search_filter_badge"),
                        ) {
                            Text(
                                text = activeFilterCount.toString(),
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onPrimary,
                                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 1.dp),
                            )
                        }
                    }
                }
            },
            modifier = Modifier
                .stripFocusableItem()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("area_search_filter_button"),
        )
        ThemedChip(
            selected = selectMode,
            onClick = onToggleSelectMode,
            leadingIcon = {
                Icon(
                    imageVector = LinkpointIcons.Action.Checklist,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            },
            label = {
                Text(
                    stringResource(
                        if (selectMode) FeatureWorldToolsR.string.world_world_ao_done else FeatureWorldToolsR.string.settings_parcel_bounds_select_mode,
                    ),
                )
            },
            modifier = Modifier
                .stripFocusableItem()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("area_search_select_toggle"),
        )
    }
}
