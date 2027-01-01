package app.linkpoint.wear.ui

import androidx.annotation.StringRes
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
import app.linkpoint.core.wear.WearCommand
import app.linkpoint.core.wear.WearGesturesSnapshot
import app.linkpoint.core.wear.WearLocalChatType
import app.linkpoint.wear.R

private data class BuiltInWearEmote(
    val id: String,
    @param:StringRes val labelRes: Int,
    val chatCommand: String,
)

private val BUILT_IN_WEAR_EMOTES = listOf(
    BuiltInWearEmote(id = "wave", labelRes = R.string.wear_emote_wave, chatCommand = "/me waves"),
    BuiltInWearEmote(id = "dance", labelRes = R.string.wear_emote_dance, chatCommand = "/me dances"),
    BuiltInWearEmote(id = "clap", labelRes = R.string.wear_emote_clap, chatCommand = "/me claps"),
    BuiltInWearEmote(id = "laugh", labelRes = R.string.wear_emote_laugh, chatCommand = "/me laughs"),
)

@Composable
internal fun WearEmotesScreen(
    isConnected: Boolean,
    gesturesSnapshot: WearGesturesSnapshot,
    offWristAwayEnabled: Boolean,
    offWristSensorAvailable: Boolean,
    onToggleOffWristAway: (Boolean) -> Unit,
    listState: TransformingLazyColumnState,
    isSending: Boolean,
    feedbackBanner: (@Composable (Modifier, SurfaceTransformation?) -> Unit)?,
    onTriggerGesture: (WearCommand.TriggerGesture) -> Unit,
    onSendEmoteChat: (WearCommand.SendLocalChat) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val norm = gesturesSnapshot.normalized()
    val effectiveConnected = isConnected && norm.connected
    val canSend = isConnected && !isSending
    val palette = LocalWearStatusColors.current
    val transformationSpec = rememberTransformationSpec()

    TransformingLazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag(WearCompanionTestTags.EMOTES_LIST),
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
                    text = stringResource(R.string.wear_emotes_title),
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
                Text(
                    text = stringResource(R.string.wear_status_disconnected_hint),
                    color = palette.textSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(WearCompanionTestTags.EMOTES_OFFLINE_TEXT),
                )
            }
        } else {
            if (effectiveConnected && norm.gestures.isNotEmpty()) {
                items(norm.gestures, key = { it.itemId }) { gesture ->
                    WearAudioButton(
                        onClick = {
                            onTriggerGesture(WearCommand.TriggerGesture(itemId = gesture.itemId))
                        },
                        enabled = canSend,
                        colors = ButtonDefaults.filledTonalButtonColors(),
                        transformation = SurfaceTransformation(transformationSpec),
                        label = {
                            Text(
                                text = isolateWearDynamicName(gesture.name),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        secondaryLabel = {
                            Text(
                                text = stringResource(R.string.wear_emotes_kind_gesture),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .transformedHeight(this, transformationSpec)
                            .testTag("${WearCompanionTestTags.EMOTE_GESTURE_PREFIX}${gesture.itemId}"),
                    )
                }
            } else {
                item {
                    Text(
                        text = stringResource(R.string.wear_emotes_no_gestures),
                        color = palette.textSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag(WearCompanionTestTags.EMOTES_EMPTY_GESTURES_TEXT),
                    )
                }
            }

            items(BUILT_IN_WEAR_EMOTES, key = { it.id }) { emote ->
                WearAudioButton(
                    onClick = {
                        onSendEmoteChat(
                            WearCommand.SendLocalChat(
                                message = emote.chatCommand,
                                chatType = WearLocalChatType.SAY,
                            ),
                        )
                    },
                    enabled = canSend,
                    colors = ButtonDefaults.filledTonalButtonColors(),
                    transformation = SurfaceTransformation(transformationSpec),
                    label = {
                        Text(
                            text = stringResource(emote.labelRes),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    secondaryLabel = {
                        Text(
                            text = "/me",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec)
                        .testTag("${WearCompanionTestTags.EMOTE_BUILTIN_PREFIX}${emote.id}"),
                )
            }

            item {
                val autoAwayLabel = when {
                    !offWristSensorAvailable -> stringResource(R.string.wear_off_wrist_away_unavailable)
                    offWristAwayEnabled -> stringResource(R.string.wear_off_wrist_away_on)
                    else -> stringResource(R.string.wear_off_wrist_away_off)
                }
                val autoAwayColors = if (offWristSensorAvailable && offWristAwayEnabled) {
                    ButtonDefaults.buttonColors(
                        containerColor = palette.away,
                        contentColor = palette.onAway,
                        secondaryContentColor = palette.onAway,
                    )
                } else {
                    ButtonDefaults.filledTonalButtonColors()
                }
                WearAudioCompactButton(
                    onClick = { onToggleOffWristAway(!offWristAwayEnabled) },
                    enabled = offWristSensorAvailable,
                    colors = autoAwayColors,
                    transformation = SurfaceTransformation(transformationSpec),
                    label = {
                        Text(
                            text = autoAwayLabel,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec)
                        .testTag(WearCompanionTestTags.EMOTES_AUTO_AWAY_PILL),
                )
            }
        }

        item {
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
