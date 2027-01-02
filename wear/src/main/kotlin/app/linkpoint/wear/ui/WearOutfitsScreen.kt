package app.linkpoint.wear.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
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
import app.linkpoint.core.wear.WearOutfitSwitchState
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
    modifier: Modifier = Modifier,
) {
    val norm = outfitsSnapshot.normalized()
    val effectiveConnected = isConnected && norm.connected
    val isSwitching = effectiveConnected && norm.switchState == WearOutfitSwitchState.SWITCHING
    val canMutate = effectiveConnected && !isSending && !isSwitching
    val palette = LocalWearStatusColors.current
    val transformationSpec = rememberTransformationSpec()
    val contentPadding = WearSpacingTokens.rememberScreenContentPadding()
    val currentEmitFeedback by rememberUpdatedState(rememberWearFeedback())
    var lastHandledStatus by remember {
        mutableStateOf(
            if (effectiveConnected) {
                Triple(norm.switchState, norm.pendingOutfitId, norm.statusMessage)
            } else {
                Triple(WearOutfitSwitchState.IDLE, null, null)
            },
        )
    }

    LaunchedEffect(effectiveConnected, norm.switchState, norm.pendingOutfitId, norm.statusMessage) {
        val nextStatus = if (effectiveConnected) {
            Triple(norm.switchState, norm.pendingOutfitId, norm.statusMessage)
        } else {
            Triple(WearOutfitSwitchState.IDLE, null, null)
        }
        if (nextStatus == lastHandledStatus) return@LaunchedEffect
        lastHandledStatus = nextStatus
        when (nextStatus.first) {
            WearOutfitSwitchState.APPLIED -> currentEmitFeedback(WearFeedbackCue.SUCCESS)

            WearOutfitSwitchState.FAILED -> currentEmitFeedback(WearFeedbackCue.ERROR)

            WearOutfitSwitchState.IDLE,
            WearOutfitSwitchState.SWITCHING,
            -> Unit
        }
    }

    TransformingLazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag(WearCompanionTestTags.OUTFITS_LIST),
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
                    text = stringResource(R.string.wear_outfits_title),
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

        if (!effectiveConnected) {
            item {
                WearOfflineBanner(
                    transformation = SurfaceTransformation(transformationSpec),
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec)
                        .testTag(WearCompanionTestTags.OUTFITS_OFFLINE_TEXT),
                )
            }
        }

        if (effectiveConnected && norm.switchState != WearOutfitSwitchState.IDLE) {
            item {
                val statusHeader = when (norm.switchState) {
                    WearOutfitSwitchState.SWITCHING -> stringResource(R.string.wear_outfits_switching)
                    WearOutfitSwitchState.APPLIED -> stringResource(R.string.wear_outfits_applied)
                    WearOutfitSwitchState.FAILED -> stringResource(R.string.wear_outfits_failed)
                    WearOutfitSwitchState.IDLE -> ""
                }
                val statusColor = when (norm.switchState) {
                    WearOutfitSwitchState.SWITCHING -> palette.active
                    WearOutfitSwitchState.APPLIED -> palette.positive
                    WearOutfitSwitchState.FAILED -> palette.error
                    WearOutfitSwitchState.IDLE -> palette.textSecondary
                }
                val statusLiveRegion = when (norm.switchState) {
                    WearOutfitSwitchState.SWITCHING,
                    WearOutfitSwitchState.APPLIED,
                    -> LiveRegionMode.Polite

                    WearOutfitSwitchState.FAILED -> LiveRegionMode.Assertive

                    WearOutfitSwitchState.IDLE -> null
                }
                val targetOutfitName = norm.pendingOutfitId?.let { pendingId ->
                    norm.outfits.firstOrNull { it.folderId == pendingId }?.name
                }
                WearInfoCard(
                    containerColor = palette.cardSurface,
                    contentColor = palette.textSecondary,
                    titleColor = palette.textPrimary,
                    timeColor = statusColor,
                    transformation = SurfaceTransformation(transformationSpec),
                    liveRegionMode = statusLiveRegion,
                    title = {
                        Text(
                            text = targetOutfitName?.let { isolateWearDynamicName(it) }
                                ?: stringResource(R.string.wear_outfits_title),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    time = {
                        Text(
                            text = statusHeader,
                            color = statusColor,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec)
                        .testTag(WearCompanionTestTags.OUTFITS_STATUS_CARD),
                ) {
                    norm.statusMessage?.let { msg ->
                        Text(
                            text = msg,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        val activeTitle = norm.activeOutfitTitle
        if (activeTitle != null) {
            item {
                WearInfoCard(
                    containerColor = palette.cardSurface,
                    contentColor = palette.textSecondary,
                    titleColor = palette.textPrimary,
                    timeColor = palette.active,
                    transformation = SurfaceTransformation(transformationSpec),
                    title = {
                        Text(
                            text = isolateWearDynamicName(activeTitle),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    time = {
                        Text(
                            text = stringResource(R.string.wear_outfits_active_badge),
                            color = palette.active,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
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
                        color = palette.textSecondary,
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
                val isPending = isSwitching && outfit.folderId == norm.pendingOutfitId
                WearPrimaryActionChip(
                    onClick = {
                        onWearOutfit(
                            WearCommand.WearSavedOutfit(
                                folderId = outfit.folderId,
                                replace = true,
                            ),
                        )
                    },
                    iconRes = if (isActive) R.drawable.ic_wear_confirm else R.drawable.ic_wear_outfits,
                    iconTagKey = "outfit_${outfit.folderId}",
                    enabled = canMutate && !isActive,
                    colors = if (isActive) {
                        ButtonDefaults.buttonColors(
                            containerColor = palette.active,
                            contentColor = palette.onActive,
                            secondaryContentColor = palette.onActive,
                        )
                    } else {
                        ButtonDefaults.filledTonalButtonColors()
                    },
                    transformation = SurfaceTransformation(transformationSpec),
                    label = {
                        Text(
                            text = isolateWearDynamicName(outfit.name),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    secondaryLabel = when {
                        isPending -> {
                            {
                                Text(
                                    text = stringResource(R.string.wear_outfits_switching),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        isActive -> {
                            {
                                Text(
                                    text = stringResource(R.string.wear_outfits_active_badge),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        else -> null
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec)
                        .testTag("${WearCompanionTestTags.OUTFIT_ITEM_PREFIX}${outfit.folderId}"),
                )
            }
        }
    }
}
