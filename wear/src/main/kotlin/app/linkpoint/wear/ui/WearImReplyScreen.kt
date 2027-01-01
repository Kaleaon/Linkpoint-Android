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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnState
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CardDefaults
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import app.linkpoint.core.wear.WearCommand
import app.linkpoint.core.wear.WearImPreview
import app.linkpoint.core.wear.WearImUnreadSnapshot
import app.linkpoint.wear.R

private const val REMOTE_INPUT_KEY = "linkpoint_wear_im_reply"
private const val ACTION_REMOTE_INPUT = "android.support.wearable.input.action.REMOTE_INPUT"
private const val EXTRA_REMOTE_INPUTS = "android.support.wearable.input.extra.REMOTE_INPUTS"

internal fun buildImReplyRemoteInputIntent(promptLabel: String): Intent {
    val remoteInput = RemoteInput.Builder(REMOTE_INPUT_KEY)
        .setLabel(promptLabel)
        .build()
    return Intent(ACTION_REMOTE_INPUT).apply {
        putExtra(EXTRA_REMOTE_INPUTS, arrayOf(remoteInput))
    }
}

internal fun extractImReplyText(resultData: Intent?): String? {
    val bundle = resultData?.let { RemoteInput.getResultsFromIntent(it) } ?: return null
    return bundle.getCharSequence(REMOTE_INPUT_KEY)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
}

@Composable
internal fun WearImReplyScreen(
    isConnected: Boolean,
    unreadIms: WearImUnreadSnapshot,
    listState: TransformingLazyColumnState,
    isSending: Boolean,
    feedbackBanner: (@Composable (Modifier, SurfaceTransformation?) -> Unit)?,
    onSelectThread: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val threads = unreadIms.normalized().threads
    val palette = LocalWearStatusColors.current
    val transformationSpec = rememberTransformationSpec()

    TransformingLazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag(WearCompanionTestTags.IM_LIST),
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
                    text = stringResource(R.string.wear_im_title),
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
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec)
                        .testTag(WearCompanionTestTags.IM_OFFLINE_BANNER),
                )
            }
        }

        if (threads.isEmpty()) {
            item {
                Text(
                    text = stringResource(R.string.wear_im_empty),
                    color = palette.textSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(WearCompanionTestTags.IM_EMPTY_TEXT),
                )
            }
        } else {
            items(threads, key = { it.peerId }) { thread ->
                WearAudioTitleCard(
                    onClick = { onSelectThread(thread.peerId) },
                    enabled = !isSending,
                    colors = CardDefaults.cardColors(
                        containerColor = palette.cardSurface,
                        contentColor = palette.textSecondary,
                        titleColor = palette.textPrimary,
                        timeColor = palette.online,
                    ),
                    transformation = SurfaceTransformation(transformationSpec),
                    audioCue = null,
                    title = {
                        Text(
                            text = isolateWearDynamicName(thread.peerName),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    time = {
                        Text(
                            text = pluralStringResource(
                                R.plurals.wear_unread_im_count,
                                thread.unreadCount,
                                thread.unreadCount,
                            ),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec)
                        .testTag("${WearCompanionTestTags.IM_THREAD_PREFIX}${thread.peerId}"),
                ) {
                    Text(
                        text = thread.lastMessagePreview,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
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

@Composable
internal fun WearImThreadScreen(
    isConnected: Boolean,
    peerId: String,
    unreadIms: WearImUnreadSnapshot,
    listState: TransformingLazyColumnState,
    isSending: Boolean,
    feedbackBanner: (@Composable (Modifier, SurfaceTransformation?) -> Unit)?,
    onSendReply: (WearCommand.SendImReply) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val canMutate = isConnected && !isSending
    var dictateUnavailable by remember { mutableStateOf(false) }
    val palette = LocalWearStatusColors.current
    val transformationSpec = rememberTransformationSpec()

    val selectedThread: WearImPreview? = unreadIms.normalized().threads
        .firstOrNull { it.peerId == peerId }

    val remoteInputLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { activityResult ->
        val thread = selectedThread ?: return@rememberLauncherForActivityResult
        val dictated = extractImReplyText(activityResult.data) ?: return@rememberLauncherForActivityResult
        onSendReply(
            WearCommand.SendImReply(
                peerId = thread.peerId,
                message = dictated,
                peerName = thread.peerName,
            ),
        )
    }

    val cannedReplies = listOf(
        stringResource(R.string.wear_im_quick_reply_omw),
        stringResource(R.string.wear_im_quick_reply_brb),
        stringResource(R.string.wear_im_quick_reply_thanks),
        stringResource(R.string.wear_im_quick_reply_busy),
    )

    TransformingLazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag(WearCompanionTestTags.IM_LIST),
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
                    text = selectedThread?.peerName?.let { isolateWearDynamicName(it) }
                        ?: stringResource(R.string.wear_im_title),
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
                        .testTag(WearCompanionTestTags.IM_THREAD_OFFLINE_BANNER),
                )
            }
        }

        if (selectedThread != null) {
            item {
                WearInfoCard(
                    containerColor = palette.cardSurface,
                    contentColor = palette.textSecondary,
                    titleColor = palette.textPrimary,
                    transformation = SurfaceTransformation(transformationSpec),
                    title = {
                        Text(
                            text = isolateWearDynamicName(selectedThread.peerName),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec)
                        .testTag(WearCompanionTestTags.IM_THREAD_PREVIEW_CARD),
                ) {
                    Text(
                        text = selectedThread.lastMessagePreview,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            item {
                val prompt = stringResource(
                    R.string.wear_im_reply_prompt,
                    isolateWearDynamicName(selectedThread.peerName),
                )
                WearAudioButton(
                    onClick = {
                        dictateUnavailable = false
                        val launched = runCatching {
                            remoteInputLauncher.launch(buildImReplyRemoteInputIntent(prompt))
                        }.isSuccess
                        if (!launched) {
                            dictateUnavailable = true
                        }
                    },
                    enabled = canMutate,
                    colors = ButtonDefaults.buttonColors(),
                    transformation = SurfaceTransformation(transformationSpec),
                    label = {
                        Text(
                            text = stringResource(R.string.wear_im_reply_dictate),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec)
                        .testTag(WearCompanionTestTags.IM_DICTATE_CHIP),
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
                            .testTag(WearCompanionTestTags.IM_DICTATE_UNAVAILABLE_TEXT),
                    )
                }
            }

            items(cannedReplies) { replyText ->
                WearAudioButton(
                    onClick = {
                        onSendReply(
                            WearCommand.SendImReply(
                                peerId = selectedThread.peerId,
                                message = replyText,
                                peerName = selectedThread.peerName,
                            ),
                        )
                    },
                    enabled = canMutate,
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
                        .testTag("${WearCompanionTestTags.IM_CANNED_CHIP_PREFIX}$replyText"),
                )
            }
        } else {
            item {
                Text(
                    text = stringResource(R.string.wear_im_empty),
                    color = palette.textSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(WearCompanionTestTags.IM_EMPTY_TEXT),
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
