package app.linkpoint.wear.ui

import android.app.RemoteInput
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnState
import androidx.wear.compose.foundation.lazy.itemsIndexed
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import app.linkpoint.core.wear.WearCommand
import app.linkpoint.core.wear.WearLocalChatSnapshot
import app.linkpoint.core.wear.WearLocalChatType
import app.linkpoint.wear.R

private const val LOCAL_CHAT_REMOTE_INPUT_KEY = "linkpoint_wear_local_chat"
private const val ACTION_REMOTE_INPUT = "android.support.wearable.input.action.REMOTE_INPUT"
private const val EXTRA_REMOTE_INPUTS = "android.support.wearable.input.extra.REMOTE_INPUTS"

internal fun buildLocalChatRemoteInputIntent(promptLabel: String): Intent {
    val remoteInput = RemoteInput.Builder(LOCAL_CHAT_REMOTE_INPUT_KEY)
        .setLabel(promptLabel)
        .build()
    return Intent(ACTION_REMOTE_INPUT).apply {
        putExtra(EXTRA_REMOTE_INPUTS, arrayOf(remoteInput))
    }
}

internal fun extractLocalChatText(resultData: Intent?): String? {
    val bundle = resultData?.let { RemoteInput.getResultsFromIntent(it) } ?: return null
    return bundle.getCharSequence(LOCAL_CHAT_REMOTE_INPUT_KEY)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
}

@Composable
internal fun WearLocalChatScreen(
    isConnected: Boolean,
    regionName: String?,
    localChatSnapshot: WearLocalChatSnapshot,
    listState: TransformingLazyColumnState,
    isSending: Boolean,
    feedbackBanner: (@Composable (Modifier, SurfaceTransformation?) -> Unit)?,
    onSendLocalChat: (WearCommand.SendLocalChat) -> Unit,
    onOpenEmotes: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val norm = localChatSnapshot.normalized()
    val effectiveConnected = isConnected && norm.connected
    val canSend = isConnected && !isSending
    var chatType by rememberSaveable { mutableStateOf(WearLocalChatType.SAY) }
    var dictateUnavailable by remember { mutableStateOf(false) }
    val palette = LocalWearStatusColors.current
    val transformationSpec = rememberTransformationSpec()
    val contentPadding = WearSpacingTokens.rememberScreenContentPadding()

    val remoteInputLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { activityResult ->
        val dictated = extractLocalChatText(activityResult.data) ?: return@rememberLauncherForActivityResult
        onSendLocalChat(
            WearCommand.SendLocalChat(
                message = dictated,
                chatType = chatType,
            ),
        )
    }

    val quickReplies = listOf(
        stringResource(R.string.wear_local_chat_quick_hi),
        stringResource(R.string.wear_local_chat_quick_great_set),
        stringResource(R.string.wear_im_quick_reply_brb),
        stringResource(R.string.wear_im_quick_reply_thanks),
    )

    TransformingLazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag(WearCompanionTestTags.LOCAL_CHAT_LIST),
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
                    text = stringResource(R.string.wear_local_chat_title),
                    color = palette.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (isConnected && !regionName.isNullOrBlank()) {
            item {
                Text(
                    text = isolateWearDynamicName(regionName),
                    color = palette.online,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(WearCompanionTestTags.LOCAL_CHAT_REGION_TEXT),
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
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec)
                        .testTag(WearCompanionTestTags.LOCAL_CHAT_OFFLINE_TEXT),
                )
            }
        } else {
            item(key = WearCompanionTestTags.LOCAL_CHAT_DICTATE_CHIP) {
                val prompt = if (chatType == WearLocalChatType.WHISPER) {
                    stringResource(R.string.wear_local_chat_dictate_prompt_whisper)
                } else {
                    stringResource(R.string.wear_local_chat_dictate_prompt_say)
                }
                WearPrimaryActionChip(
                    onClick = {
                        dictateUnavailable = false
                        val launched = runCatching {
                            remoteInputLauncher.launch(buildLocalChatRemoteInputIntent(prompt))
                        }.isSuccess
                        if (!launched) {
                            dictateUnavailable = true
                        }
                    },
                    iconRes = R.drawable.ic_wear_voice_mic,
                    iconTagKey = "local_chat_dictate",
                    enabled = canSend,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.primaryContainer,
                        contentColor = palette.onPrimaryContainer,
                        secondaryContentColor = palette.onPrimaryContainer,
                    ),
                    transformation = SurfaceTransformation(transformationSpec),
                    label = {
                        Text(
                            text = stringResource(R.string.wear_local_chat_dictate),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec)
                        .testTag(WearCompanionTestTags.LOCAL_CHAT_DICTATE_CHIP),
                )
            }

            item(key = WearCompanionTestTags.LOCAL_CHAT_MODE_CHIP) {
                val modeLabel = if (chatType == WearLocalChatType.WHISPER) {
                    stringResource(R.string.wear_local_chat_mode_whisper)
                } else {
                    stringResource(R.string.wear_local_chat_mode_say)
                }
                val modeIconRes = if (chatType == WearLocalChatType.WHISPER) {
                    R.drawable.ic_wear_volume_off
                } else {
                    R.drawable.ic_wear_volume_on
                }
                WearPrimaryCompactChip(
                    onClick = {
                        chatType = if (chatType == WearLocalChatType.SAY) {
                            WearLocalChatType.WHISPER
                        } else {
                            WearLocalChatType.SAY
                        }
                    },
                    iconRes = modeIconRes,
                    iconTagKey = "local_chat_mode",
                    enabled = canSend,
                    colors = ButtonDefaults.filledTonalButtonColors(),
                    transformation = SurfaceTransformation(transformationSpec),
                    label = {
                        Text(
                            text = modeLabel,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec)
                        .testTag(WearCompanionTestTags.LOCAL_CHAT_MODE_CHIP),
                )
            }

            if (dictateUnavailable) {
                item {
                    Text(
                        text = stringResource(R.string.wear_im_dictate_unavailable),
                        color = palette.error,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { liveRegion = LiveRegionMode.Assertive }
                            .testTag(WearCompanionTestTags.LOCAL_CHAT_DICTATE_UNAVAILABLE_TEXT),
                    )
                }
            }

            if (!effectiveConnected || norm.messages.isEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.wear_local_chat_empty),
                        color = palette.textSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag(WearCompanionTestTags.LOCAL_CHAT_EMPTY_TEXT),
                    )
                }
            } else {
                itemsIndexed(norm.messages, key = { _, msg -> msg.id }) { index, msg ->
                    val senderColor = if (msg.outgoing || index % 2 == 1) {
                        palette.secondary
                    } else {
                        palette.primary
                    }
                    WearInfoCard(
                        containerColor = palette.cardSurface,
                        contentColor = palette.textPrimary,
                        titleColor = senderColor,
                        timeColor = palette.textSecondary,
                        transformation = SurfaceTransformation(transformationSpec),
                        title = {
                            Text(
                                text = isolateWearDynamicName(msg.senderName),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        time = if (msg.chatType == WearLocalChatType.WHISPER) {
                            {
                                Text(
                                    text = stringResource(R.string.wear_local_chat_whisper_badge),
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
                            .testTag("${WearCompanionTestTags.LOCAL_CHAT_MESSAGE_PREFIX}${msg.id}"),
                    ) {
                        Text(
                            text = msg.text,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            itemsIndexed(quickReplies, key = { index, _ -> "local_chat_quick_$index" }) { index, replyText ->
                WearPrimaryActionChip(
                    onClick = {
                        onSendLocalChat(
                            WearCommand.SendLocalChat(
                                message = replyText,
                                chatType = chatType,
                            ),
                        )
                    },
                    iconRes = R.drawable.ic_wear_reply,
                    iconTagKey = "local_chat_quick_$index",
                    enabled = canSend,
                    colors = ButtonDefaults.filledTonalButtonColors(),
                    transformation = SurfaceTransformation(transformationSpec),
                    label = {
                        Text(
                            text = replyText,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec)
                        .testTag("${WearCompanionTestTags.LOCAL_CHAT_QUICK_PREFIX}$index"),
                )
            }

            item(key = WearCompanionTestTags.LOCAL_CHAT_EMOTES_CHIP) {
                WearPrimaryCompactChip(
                    onClick = onOpenEmotes,
                    iconRes = R.drawable.ic_wear_emotes,
                    iconTagKey = "local_chat_emotes",
                    colors = ButtonDefaults.filledTonalButtonColors(),
                    transformation = SurfaceTransformation(transformationSpec),
                    audioCue = null,
                    label = {
                        Text(
                            text = stringResource(R.string.wear_nav_emotes),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec)
                        .testTag(WearCompanionTestTags.LOCAL_CHAT_EMOTES_CHIP),
                )
            }
        }
    }
}
