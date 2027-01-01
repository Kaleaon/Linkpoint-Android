package app.linkpoint.wear.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnState
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import app.linkpoint.core.wear.WearRadarSnapshot
import app.linkpoint.wear.R
import kotlin.math.roundToInt

@Composable
internal fun WearRadarScreen(
    isConnected: Boolean,
    radar: WearRadarSnapshot,
    listState: TransformingLazyColumnState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val avatars = radar.normalized().avatars
    val palette = LocalWearStatusColors.current
    val transformationSpec = rememberTransformationSpec()

    TransformingLazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag(WearCompanionTestTags.RADAR_LIST),
        state = listState,
        contentPadding = WearSpacingTokens.ScreenContentPadding,
        verticalArrangement = Arrangement.spacedBy(WearSpacingTokens.ListItemSpacing),
    ) {
        item {
            ListHeader(
                modifier = Modifier.transformedHeight(this, transformationSpec),
                transformation = SurfaceTransformation(transformationSpec),
            ) {
                Text(
                    text = stringResource(R.string.wear_radar_title),
                    color = palette.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (!isConnected) {
            item {
                WearOfflineBanner(
                    transformation = SurfaceTransformation(transformationSpec),
                    modifier = Modifier
                        .transformedHeight(this, transformationSpec)
                        .testTag(WearCompanionTestTags.RADAR_OFFLINE_BANNER),
                )
            }
        }

        if (avatars.isEmpty()) {
            item {
                Text(
                    text = stringResource(R.string.wear_radar_empty),
                    color = palette.textSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(WearCompanionTestTags.RADAR_EMPTY_TEXT),
                )
            }
        } else {
            items(avatars, key = { it.id }) { avatar ->
                val distanceLabel = avatar.distanceMeters?.let { meters ->
                    stringResource(R.string.wear_radar_distance_m, meters.roundToInt())
                } ?: stringResource(R.string.wear_region_unknown)

                WearReadOnlyRow(
                    containerColor = palette.chipSurface,
                    contentColor = palette.textPrimary,
                    secondaryContentColor = palette.textSecondary,
                    transformation = SurfaceTransformation(transformationSpec),
                    label = {
                        Text(
                            text = isolateWearDynamicName(avatar.displayName),
                            color = palette.textPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    secondaryLabel = {
                        Text(
                            text = distanceLabel,
                            color = palette.textSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec)
                        .testTag("${WearCompanionTestTags.RADAR_ITEM_PREFIX}${avatar.id}"),
                )
            }
        }

        item(key = WearCompanionTestTags.BACK_CHIP) {
            WearAudioCompactButton(
                onClick = onBack,
                colors = ButtonDefaults.filledTonalButtonColors(),
                transformation = SurfaceTransformation(transformationSpec),
                audioCue = null,
                label = {
                    Text(
                        text = stringResource(R.string.wear_action_back),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .transformedHeight(this, transformationSpec)
                    .testTag(WearCompanionTestTags.BACK_CHIP),
            )
        }
    }
}
