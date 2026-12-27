package app.linkpoint.wear.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnState
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CardDefaults
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TitleCard
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import app.linkpoint.core.wear.WearCommand
import app.linkpoint.core.wear.WearOutfitsSnapshot
import app.linkpoint.wear.R

@Composable
internal fun WearOutfitsScreen(
    isConnected: Boolean,
    outfitsSnapshot: WearOutfitsSnapshot,
    listState: TransformingLazyColumnState,
    isSending: Boolean,
    feedbackBanner: (@Composable (Modifier, SurfaceTransformation?) -> Unit)?,
    onWearOutfit: (WearCommand.WearSavedOutfit) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val norm = outfitsSnapshot.normalized()
    val effectiveConnected = isConnected && norm.connected
    val canMutate = effectiveConnected && !isSending
    val transformationSpec = rememberTransformationSpec()

    TransformingLazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag(WearCompanionTestTags.OUTFITS_LIST),
        state = listState,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item {
            ListHeader(
                modifier = Modifier.transformedHeight(this, transformationSpec),
                transformation = SurfaceTransformation(transformationSpec),
            ) {
                Text(
                    text = stringResource(R.string.wear_outfits_title),
                    color = WearStatusPalette.TextPrimary,
                    maxLines = 1,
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

        if (!effectiveConnected) {
            item {
                Text(
                    text = stringResource(R.string.wear_status_disconnected_hint),
                    color = WearStatusPalette.TextSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(WearCompanionTestTags.OUTFITS_OFFLINE_TEXT),
                )
            }
        }

        val activeTitle = norm.activeOutfitTitle
        if (activeTitle != null) {
            item {
                TitleCard(
                    onClick = {},
                    enabled = false,
                    colors = CardDefaults.cardColors(
                        containerColor = WearStatusPalette.CardSurface,
                        contentColor = WearStatusPalette.TextSecondary,
                        titleColor = WearStatusPalette.TextPrimary,
                        timeColor = WearStatusPalette.Online,
                    ),
                    transformation = SurfaceTransformation(transformationSpec),
                    title = {
                        Text(
                            text = isolateWearDynamicName(activeTitle),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    time = {
                        Text(
                            text = stringResource(R.string.wear_outfits_active_badge),
                            color = WearStatusPalette.Online,
                            maxLines = 1,
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec)
                        .testTag(WearCompanionTestTags.OUTFITS_ACTIVE_CARD),
                ) {
                    Text(
                        text = stringResource(R.string.wear_outfits_wearing_hint),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        if (norm.outfits.isEmpty()) {
            if (effectiveConnected) {
                item {
                    Text(
                        text = stringResource(R.string.wear_outfits_empty),
                        color = WearStatusPalette.TextSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag(WearCompanionTestTags.OUTFITS_EMPTY_TEXT),
                    )
                }
            }
        } else {
            items(norm.outfits, key = { it.folderId }) { outfit ->
                val isActive = outfit.folderId == norm.activeOutfitId
                WearAudioButton(
                    onClick = {
                        onWearOutfit(
                            WearCommand.WearSavedOutfit(
                                folderId = outfit.folderId,
                                replace = true,
                            ),
                        )
                    },
                    enabled = canMutate && !isActive,
                    colors = if (isActive) {
                        ButtonDefaults.buttonColors(
                            containerColor = WearStatusPalette.VoiceLive,
                            contentColor = WearStatusPalette.TextPrimary,
                            secondaryContentColor = WearStatusPalette.TextPrimary,
                        )
                    } else {
                        ButtonDefaults.filledTonalButtonColors()
                    },
                    transformation = SurfaceTransformation(transformationSpec),
                    label = {
                        Text(
                            text = isolateWearDynamicName(outfit.name),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    secondaryLabel = if (isActive) {
                        {
                            Text(
                                text = stringResource(R.string.wear_outfits_active_badge),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        null
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec)
                        .testTag("${WearCompanionTestTags.OUTFIT_ITEM_PREFIX}${outfit.folderId}"),
                )
            }
        }

        item {
            WearAudioCompactButton(
                onClick = onBack,
                colors = ButtonDefaults.filledTonalButtonColors(),
                transformation = SurfaceTransformation(transformationSpec),
                label = {
                    Text(
                        text = stringResource(R.string.wear_action_back),
                        maxLines = 1,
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
