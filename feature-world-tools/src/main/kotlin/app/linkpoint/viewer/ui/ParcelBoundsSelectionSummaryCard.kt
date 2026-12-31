package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelSelectionBounds
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
fun ParcelBoundsSelectionSummaryCard(
    selectedBounds: ParcelSelectionBounds?,
    inspectedParcel: ParcelInfo?,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = LocalLinkpointLook.current.tileShape,
        containerColor = cs.surfaceContainerLow,
        modifier = modifier
            .fillMaxWidth()
            .testTag("parcel_selection_summary"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.padding(LocalLinkpointDensity.current.listSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Text(
                text = if (selectedBounds != null) {
                    stringResource(
                        ViewerResourceBridge.stringResByName("settings_parcel_bounds_coords", "W %1\$dm · S %2\$dm · E %3\$dm · N %4\$dm"),
                        selectedBounds.west.toInt(),
                        selectedBounds.south.toInt(),
                        selectedBounds.east.toInt(),
                        selectedBounds.north.toInt(),
                    )
                } else {
                    stringResource(ViewerResourceBridge.stringResByName("settings_parcel_bounds_no_selection", "Drag across the map to select a 4m-aligned parcel area."))
                },
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.testTag("parcel_selection_bounds_text"),
            )
            Text(
                text = if (selectedBounds != null) {
                    stringResource(
                        FeatureWorldToolsR.string.settings_parcel_bounds_area,
                        BuyLandModalDefaults.formatWholeNumber(selectedBounds.areaSqm),
                    )
                } else {
                    stringResource(FeatureWorldToolsR.string.settings_parcel_bounds_area_none)
                },
                style = MaterialTheme.typography.labelMedium,
                color = contentCs.primary,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.testTag("parcel_selection_area_text"),
            )
            val inspectedName = inspectedParcel?.name?.takeIf { it.isNotBlank() }
            if (selectedBounds != null && inspectedName != null) {
                Text(
                    text = inspectedName,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("parcel_selection_inspected_name_text"),
                )
            }
        }
    }
}
