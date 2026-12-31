package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/** Localized region-rating label; English resources are byte-identical to core labels. */
@Composable
fun localizedRegionRatingLabel(kind: RegionRatingKind): String = stringResource(
    when (kind) {
        RegionRatingKind.GENERAL -> UiComponentsR.string.world_map_sim_rating_general
        RegionRatingKind.MODERATE -> UiComponentsR.string.world_map_sim_rating_moderate
        RegionRatingKind.ADULT -> UiComponentsR.string.world_map_sim_rating_adult
        RegionRatingKind.OFFLINE -> UiComponentsR.string.world_map_sim_status_offline
        RegionRatingKind.WATER -> UiComponentsR.string.world_map_sim_status_water
        RegionRatingKind.UNKNOWN -> UiComponentsR.string.world_map_sim_rating_unknown
    },
)
