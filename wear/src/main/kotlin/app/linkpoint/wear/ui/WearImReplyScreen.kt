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
import androidx.wear.compose.foundation.lazy.itemsIndexed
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
    modifier: Modifier = Modifier,
) {
    val threads = unreadIms.normalized().threads
    val palette = LocalWearStatusColors.current
    val transformationSpec = rememberTransformationSpec()
    val contentPadding = WearSpacingTokens.rememberScreenContentPadding()

    TransformingLazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag(WearCompanionTestTags.IM_LIST),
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
    modifier: Modifier = Modifier,
    fallbackPeerName: String? = null,
    onMarkThreadRead: (WearCommand.MarkThreadRead) -> Unit = {},
) {
    val canMutate = isConnected && !isSending
    var dictateUnavailable by remember { mutableStateOf(false) }
    val palette = LocalWearStatusColors.current
    val transformationSpec = rememberTransformationSpec()
    val contentPadding = WearSpacingTokens.rememberScreenContentPadding()

    val selectedThread: WearImPreview? = unreadIms.normalized().threads
        .firstOrNull { it.peerId == peerId }
    val effectivePeerName = selectedThread?.peerName
        ?: fallbackPeerName?.trim()?.takeIf { it.isNotEmpty() }
    val hasTargetPeer = selectedThread != null || (peerId.isNotBlank() && effectivePeerName != null)

    val remoteInputLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { activityResult ->
        if (!hasTargetPeer) return@rememberLauncherForActivityResult
        val dictated = extractImReplyText(activityResult.data) ?: return@rememberLauncherForActivityResult
        onSendReply(
            WearCommand.SendImReply(
                peerId = selectedThread?.peerId ?: peerId,
                message = dictated,
                peerName = effectivePeerName,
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
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(WearSpacingTokens.ListItemSpacing),
    ) {
        item {
            ListHeader(
                modifier = Modifier.transformedHeight(this, transformationSpec),
                transformation = SurfaceTransformation(transformationSpec),
            ) {
                Text(
                    text = effectivePeerName?.let { isolateWearDynamicName(it) }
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

        if (hasTargetPeer) {
            val targetPeerId = selectedThread?.peerId ?: peerId
            val targetPeerName = effectivePeerName.orEmpty()

            item {
                val previewText = selectedThread?.lastMessagePreview
                    ?: stringResource(R.string.wear_im_no_unread_preview)
                WearInfoCard(
                    containerColor = palette.cardSurface,
                    contentColor = palette.textSecondary,
                    titleColor = palette.textPrimary,
                    transformation = SurfaceTransformation(transformationSpec),
                    title = {
                        Text(
                            text = isolateWearDynamicName(targetPeerName),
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
                        text = previewText,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            item(key = WearCompanionTestTags.IM_DICTATE_CHIP) {
                val prompt = stringResource(
                    R.string.wear_im_reply_prompt,
                    isolateWearDynamicName(targetPeerName),
                )
                WearPrimaryActionChip(
                    onClick = {
                        dictateUnavailable = false
                        val launched = runCatching {
                            remoteInputLauncher.launch(buildImReplyRemoteInputIntent(prompt))
                        }.isSuccess
                        if (!launched) {
                            dictateUnavailable = true
                        }
                    },
                    iconRes = R.drawable.ic_wear_voice_mic,
                    iconTagKey = "im_dictate",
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

            item {
                WearAudioButton(
                    onClick = {
                        onMarkThreadRead(WearCommand.MarkThreadRead(peerId = targetPeerId))
                    },
                    enabled = canMutate && (selectedThread?.unreadCount ?: 0) > 0,
                    colors = ButtonDefaults.filledTonalButtonColors(),
                    transformation = SurfaceTransformation(transformationSpec),
                    label = {
                        Text(
                            text = stringResource(R.string.wear_im_mark_read),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec)
                        .testTag(WearCompanionTestTags.IM_MARK_READ_CHIP),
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

            itemsIndexed(cannedReplies, key = { index, _ -> "im_canned_$index" }) { index, replyText ->
                WearPrimaryActionChip(
                    onClick = {
                        onSendReply(
                            WearCommand.SendImReply(
                                peerId = targetPeerId,
                                message = replyText,
                                peerName = targetPeerName,
                            ),
                        )
                    },
                    iconRes = R.drawable.ic_wear_reply,
                    iconTagKey = "im_canned_$index",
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
    }
}
