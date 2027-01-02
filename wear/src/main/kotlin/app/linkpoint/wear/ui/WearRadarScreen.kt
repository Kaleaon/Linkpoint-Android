package app.linkpoint.wear.ui

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import app.linkpoint.core.wear.WearCommand
import app.linkpoint.core.wear.WearNearbyAvatar
import app.linkpoint.core.wear.WearRadarSnapshot
import app.linkpoint.wear.R
import kotlinx.coroutines.CancellationException
import kotlin.math.roundToInt

@Composable
internal fun WearRadarScreen(
    isConnected: Boolean,
    radar: WearRadarSnapshot,
    listState: TransformingLazyColumnState,
    modifier: Modifier = Modifier,
    isSending: Boolean = false,
    feedbackBanner: (@Composable (Modifier, SurfaceTransformation?) -> Unit)? = null,
    onOfferTeleport: (WearCommand.OfferTeleport) -> Unit = {},
    onOpenIm: (peerId: String, peerName: String) -> Unit = { _, _ -> },
) {
    val avatars = radar.normalized().avatars
    val palette = LocalWearStatusColors.current
    val transformationSpec = rememberTransformationSpec()
    val contentPadding = WearSpacingTokens.rememberScreenContentPadding()
    var selectedAvatar by remember { mutableStateOf<WearNearbyAvatar?>(null) }
    val canMutate = isConnected && !isSending

    TransformingLazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag(WearCompanionTestTags.RADAR_LIST),
        state = listState,
        contentPadding = contentPadding,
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

        if (feedbackBanner != null) {
            item {
                feedbackBanner(
                    Modifier.transformedHeight(this, transformationSpec),
                    SurfaceTransformation(transformationSpec),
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

                WearAudioButton(
                    onClick = { selectedAvatar = avatar },
                    enabled = true,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = palette.chipSurface,
                        contentColor = palette.textPrimary,
                        secondaryContentColor = palette.textSecondary,
                    ),
                    transformation = SurfaceTransformation(transformationSpec),
                    audioCue = null,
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
    }

    // ui-audio-quiet: WearAudioAlertDialog emits MODAL_DISMISS when visible transitions to false
    PredictiveBackHandler(enabled = selectedAvatar != null) { progressFlow ->
        try {
            progressFlow.collect {}
            selectedAvatar = null
        } catch (e: CancellationException) {
            throw e
        }
    }

    val activeAvatar = selectedAvatar
    val activeDistanceLabel = activeAvatar?.distanceMeters?.let { meters ->
        stringResource(R.string.wear_radar_distance_m, meters.roundToInt())
    } ?: stringResource(R.string.wear_region_unknown)

    WearAudioAlertDialog(
        visible = activeAvatar != null,
        onDismissRequest = { selectedAvatar = null },
        modifier = Modifier.testTag(WearCompanionTestTags.RADAR_ACTION_SHEET),
        title = {
            Text(
                text = activeAvatar?.let { isolateWearDynamicName(it.displayName) }.orEmpty(),
                color = palette.textPrimary,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            Text(
                text = activeDistanceLabel,
                color = palette.textSecondary,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
    ) {
        item {
            WearAudioButton(
                onClick = {
                    val target = activeAvatar ?: return@WearAudioButton
                    selectedAvatar = null
                    onOfferTeleport(
                        WearCommand.OfferTeleport(
                            peerId = target.id,
                            peerName = target.displayName,
                        ),
                    )
                },
                enabled = canMutate,
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.positive,
                    contentColor = palette.onPositive,
                ),
                audioCue = null,
                label = {
                    Text(
                        text = stringResource(R.string.wear_radar_offer_teleport),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(WearCompanionTestTags.RADAR_OFFER_TELEPORT_CHIP),
            )
        }
        item {
            WearAudioButton(
                onClick = {
                    val target = activeAvatar ?: return@WearAudioButton
                    selectedAvatar = null
                    onOpenIm(target.id, target.displayName)
                },
                enabled = canMutate,
                colors = ButtonDefaults.filledTonalButtonColors(),
                audioCue = null,
                label = {
                    Text(
                        text = stringResource(R.string.wear_radar_send_im),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(WearCompanionTestTags.RADAR_SEND_IM_CHIP),
            )
        }
        item {
            WearAudioCompactButton(
                onClick = { selectedAvatar = null },
                colors = ButtonDefaults.filledTonalButtonColors(),
                audioCue = null,
                label = {
                    Text(
                        text = stringResource(R.string.wear_action_cancel),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(WearCompanionTestTags.RADAR_ACTION_CANCEL_CHIP),
            )
        }
    }
}
