package app.linkpoint.wear.ui

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnState
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import app.linkpoint.core.wear.WearCommand
import app.linkpoint.core.wear.WearOfferKind
import app.linkpoint.core.wear.WearOffersSnapshot
import app.linkpoint.wear.R
import kotlinx.coroutines.CancellationException

@Composable
private fun wearOfferKindLabel(kind: WearOfferKind): String = when (kind) {
    WearOfferKind.LURE -> stringResource(R.string.wear_offer_kind_lure)
    WearOfferKind.FRIEND -> stringResource(R.string.wear_offer_kind_friend)
    WearOfferKind.INVENTORY -> stringResource(R.string.wear_offer_kind_inventory)
    WearOfferKind.GROUP_INVITE -> stringResource(R.string.wear_offer_kind_group)
    WearOfferKind.TELEPORT_REQUEST -> stringResource(R.string.wear_offer_kind_tp_request)
    WearOfferKind.CONFERENCE_INVITE -> stringResource(R.string.wear_offer_kind_conference)
}

@Composable
internal fun WearOffersScreen(
    isConnected: Boolean,
    offersSnapshot: WearOffersSnapshot,
    listState: TransformingLazyColumnState,
    isSending: Boolean,
    feedbackBanner: (@Composable (Modifier, SurfaceTransformation?) -> Unit)?,
    onRespondToOffer: (WearCommand.RespondToOffer) -> Unit,
    modifier: Modifier = Modifier,
) {
    val norm = offersSnapshot.normalized()
    val effectiveConnected = isConnected && norm.connected
    val canMutate = effectiveConnected && !isSending
    var pendingConfirmOfferId by rememberSaveable { mutableStateOf<String?>(null) }
    val confirmOffer = pendingConfirmOfferId?.let { id ->
        norm.offers.firstOrNull { it.id == id }
    }
    val palette = LocalWearStatusColors.current
    val transformationSpec = rememberTransformationSpec()
    val contentPadding = WearSpacingTokens.rememberScreenContentPadding()

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val viewportWidthDp = maxWidth
        TransformingLazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag(WearCompanionTestTags.OFFERS_LIST),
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
                        text = stringResource(R.string.wear_offers_title),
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
                            .testTag(WearCompanionTestTags.OFFERS_OFFLINE_TEXT),
                    )
                }
            }

            if (norm.offers.isEmpty()) {
                if (effectiveConnected) {
                    item {
                        Text(
                            text = stringResource(R.string.wear_offers_empty),
                            color = palette.textSecondary,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag(WearCompanionTestTags.OFFERS_EMPTY_TEXT),
                        )
                    }
                }
            } else {
                norm.offers.forEach { offer ->
                    item(key = "offer_card_${offer.id}") {
                        val kindLabel = wearOfferKindLabel(offer.kind)
                        val badgeColor = if (offer.requiresAcceptConfirmation) {
                            palette.away
                        } else {
                            palette.positive
                        }
                        WearInfoCard(
                            containerColor = palette.cardSurface,
                            contentColor = palette.textSecondary,
                            titleColor = palette.textPrimary,
                            timeColor = badgeColor,
                            transformation = SurfaceTransformation(transformationSpec),
                            title = {
                                Text(
                                    text = isolateWearDynamicName(offer.fromName),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            time = {
                                Text(
                                    text = kindLabel,
                                    color = badgeColor,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .transformedHeight(this, transformationSpec)
                                .testTag("${WearCompanionTestTags.OFFER_ITEM_PREFIX}${offer.id}"),
                        ) {
                            val detailLabel = offer.detailLabel
                            if (offer.membershipFee > 0) {
                                Text(
                                    text = stringResource(R.string.wear_offers_fee_linden, offer.membershipFee),
                                    color = palette.away,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            } else if (detailLabel != null) {
                                Text(
                                    text = isolateWearDynamicName(detailLabel),
                                    color = palette.textPrimary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (offer.messagePreview.isNotEmpty()) {
                                Text(
                                    text = offer.messagePreview,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    item(key = "offer_actions_${offer.id}") {
                        val kindLabel = wearOfferKindLabel(offer.kind)
                        val senderName = isolateWearDynamicName(offer.fromName)
                        val acceptDescription = stringResource(
                            R.string.wear_offer_accept_cd,
                            kindLabel,
                            senderName,
                        )
                        val declineDescription = stringResource(
                            R.string.wear_offer_decline_cd,
                            kindLabel,
                            senderName,
                        )
                        val fontScale = currentWearEffectiveFontScale()
                        val stackVertically =
                            viewportWidthDp < WearSpacingTokens.BinaryActionStackThresholdDp.dp || fontScale >= 1.3f
                        val showInlineActionIcon =
                            stackVertically || viewportWidthDp > WearSpacingTokens.BinaryActionStackThresholdDp.dp
                        val actionContentPadding = if (stackVertically) {
                            ButtonDefaults.ContentPadding
                        } else {
                            PaddingValues(
                                horizontal = if (showInlineActionIcon) {
                                    WearSpacingTokens.SectionSpacing
                                } else {
                                    WearSpacingTokens.BinaryActionGap
                                },
                                vertical = WearSpacingTokens.BinaryActionGap,
                            )
                        }
                        val acceptButton: @Composable (Modifier) -> Unit = { buttonModifier ->
                            WearAudioButton(
                                onClick = {
                                    if (offer.requiresAcceptConfirmation) {
                                        pendingConfirmOfferId = offer.id
                                    } else {
                                        onRespondToOffer(
                                            WearCommand.RespondToOffer(
                                                offerId = offer.id,
                                                accept = true,
                                            ),
                                        )
                                    }
                                },
                                enabled = canMutate,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.confirm,
                                    contentColor = palette.onConfirm,
                                ),
                                contentPadding = actionContentPadding,
                                icon = if (showInlineActionIcon) {
                                    {
                                        WearChipLeadingIcon(
                                            drawableRes = R.drawable.ic_wear_confirm,
                                            tagKey = "offer_accept_${offer.id}",
                                        )
                                    }
                                } else {
                                    null
                                },
                                audioCue = if (offer.requiresAcceptConfirmation) null else WearUiAudioCue.CLICK,
                                label = {
                                    Text(
                                        text = stringResource(R.string.wear_action_accept),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                modifier = buttonModifier
                                    .heightIn(min = WearSpacingTokens.MinTouchTarget)
                                    .semantics { contentDescription = acceptDescription }
                                    .testTag("${WearCompanionTestTags.OFFER_ACCEPT_PREFIX}${offer.id}"),
                            )
                        }
                        val declineButton: @Composable (Modifier) -> Unit = { buttonModifier ->
                            WearAudioButton(
                                onClick = {
                                    onRespondToOffer(
                                        WearCommand.RespondToOffer(
                                            offerId = offer.id,
                                            accept = false,
                                        ),
                                    )
                                },
                                enabled = canMutate,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.danger,
                                    contentColor = palette.onDanger,
                                ),
                                contentPadding = actionContentPadding,
                                icon = if (showInlineActionIcon) {
                                    {
                                        WearChipLeadingIcon(
                                            drawableRes = R.drawable.ic_wear_close,
                                            tagKey = "offer_decline_${offer.id}",
                                        )
                                    }
                                } else {
                                    null
                                },
                                label = {
                                    Text(
                                        text = stringResource(R.string.wear_action_decline),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                modifier = buttonModifier
                                    .heightIn(min = WearSpacingTokens.MinTouchTarget)
                                    .semantics { contentDescription = declineDescription }
                                    .testTag("${WearCompanionTestTags.OFFER_DECLINE_PREFIX}${offer.id}"),
                            )
                        }

                        if (stackVertically) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(WearSpacingTokens.BinaryActionGap),
                            ) {
                                acceptButton(Modifier.fillMaxWidth())
                                declineButton(Modifier.fillMaxWidth())
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(WearSpacingTokens.BinaryActionGap),
                            ) {
                                acceptButton(Modifier.weight(1f))
                                declineButton(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }

    val offer = confirmOffer
    // ui-audio-quiet: WearAudioAlertDialog emits MODAL_DISMISS when visible transitions to false
    PredictiveBackHandler(enabled = offer != null) { progressFlow ->
        try {
            progressFlow.collect {}
            pendingConfirmOfferId = null
        } catch (e: CancellationException) {
            throw e
        }
    }
    WearAudioAlertDialog(
        visible = offer != null,
        onDismissRequest = { pendingConfirmOfferId = null },
        modifier = Modifier.testTag(WearCompanionTestTags.OFFER_CONFIRM_DIALOG),
        title = {
            if (offer != null) {
                val confirmTitle = if (offer.kind == WearOfferKind.LURE) {
                    stringResource(R.string.wear_offer_confirm_lure_title)
                } else {
                    stringResource(R.string.wear_offer_confirm_group_fee_title)
                }
                Text(
                    text = confirmTitle,
                    textAlign = TextAlign.Center,
                )
            }
        },
        text = {
            if (offer != null) {
                val confirmBody = if (offer.kind == WearOfferKind.LURE) {
                    stringResource(
                        R.string.wear_offer_confirm_lure_body,
                        isolateWearDynamicName(offer.fromName),
                    )
                } else {
                    stringResource(
                        R.string.wear_offer_confirm_group_fee_body,
                        isolateWearDynamicName(offer.fromName),
                        offer.membershipFee,
                    )
                }
                Text(
                    text = confirmBody,
                    textAlign = TextAlign.Center,
                )
            }
        },
    ) {
        if (offer != null) {
            item {
                WearAudioCompactButton(
                    onClick = {
                        pendingConfirmOfferId = null
                        onRespondToOffer(
                            WearCommand.RespondToOffer(
                                offerId = offer.id,
                                accept = true,
                            ),
                        )
                    },
                    enabled = canMutate,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.confirm,
                        contentColor = palette.onConfirm,
                    ),
                    audioCue = null,
                    label = {
                        Text(
                            text = stringResource(R.string.wear_action_accept),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(WearCompanionTestTags.OFFER_CONFIRM_YES),
                )
            }
            item {
                WearAudioCompactButton(
                    onClick = { pendingConfirmOfferId = null },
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
                        .testTag(WearCompanionTestTags.OFFER_CONFIRM_CANCEL),
                )
            }
        }
    }
}
