package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.QuickReplyToastController
import app.linkpoint.viewer.QuickReplyToastItem
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.safeTopBarPadding
import kotlinx.coroutines.delay

private val QUICK_REPLY_COMPACT_STACK_THRESHOLD = 360.dp

/** A quick reply can only be sent once the resident typed something real. */
internal fun canSendQuickReply(draft: String): Boolean = draft.isNotBlank()

/**
 * The single polite announcement for a toast arrival: who, what they said,
 * and - when repeats folded into the same card - how many messages the
 * card now stands for. [moreMessagesLabel] is the localized count text,
 * supplied by the caller so this stays language-free.
 */
internal fun quickReplyAnnouncement(
    title: String,
    text: String,
    messageCount: Int,
    moreMessagesLabel: String?,
): String {
    val base = listOf(title.trim(), text.trim()).filter { it.isNotEmpty() }
        .joinToString(": ")
    return if (messageCount > 1 && !moreMessagesLabel.isNullOrBlank()) {
        "$base ($moreMessagesLabel)"
    } else {
        base
    }
}

/**
 * Renders the foreground quick-reply toasts owned by [controller] and
 * drives their expiry: whenever the visible list changes, a timer is
 * armed for the next unprotected expiry and prunes on time, so the host
 * needs no tick of its own. Toasts being answered (reply focus or a
 * typed draft) are expiry-paused by the controller and never pruned
 * from under the resident.
 *
 * Sending is the host's job: [onSend] returns true only when the reply
 * actually went out, and only then is the toast dismissed - a failed
 * send keeps the card and its draft on screen. [onOpen] asks the host
 * to open the full conversation; the host dismisses via the controller
 * once it has.
 */
@Composable
fun QuickReplyToastHost(
    controller: QuickReplyToastController,
    onSend: (QuickReplyToastItem, String) -> Boolean,
    onOpen: (QuickReplyToastItem) -> Unit,
    modifier: Modifier = Modifier,
    applyTopInsetPadding: Boolean = true,
) {
    val items by controller.items.collectAsState()
    LaunchedEffect(items) {
        val nextExpiry = controller.nextExpiryMs() ?: return@LaunchedEffect
        delay((nextExpiry - System.currentTimeMillis()).coerceAtLeast(0L))
        controller.pruneExpired(System.currentTimeMillis())
    }
    if (items.isEmpty()) return
    val densityTokens = LocalLinkpointLook.current.densityTokens
    Column(
        modifier = modifier
            .then(
                if (applyTopInsetPadding) {
                    Modifier.safeTopBarPadding()
                } else {
                    Modifier
                },
            )
            .widthIn(max = 460.dp)
            .fillMaxWidth()
            .then(
                if (applyTopInsetPadding) {
                    Modifier.padding(densityTokens.screenContentPadding)
                } else {
                    Modifier
                },
            ),
        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
    ) {
        items.forEach { item ->
            QuickReplyToastCard(
                item = item,
                onDraftChange = { controller.setDraft(item.coalesceKey, it) },
                onFocusChange = { focused ->
                    controller.setReplyFocused(
                        item.coalesceKey,
                        focused,
                        System.currentTimeMillis(),
                    )
                },
                onSend = {
                    if (onSend(item, item.draft.trim())) {
                        controller.dismiss(item.coalesceKey)
                    }
                },
                onOpen = { onOpen(item) },
                onDismiss = { controller.dismiss(item.coalesceKey) },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickReplyToastCard(
    item: QuickReplyToastItem,
    onDraftChange: (String) -> Unit,
    onFocusChange: (Boolean) -> Unit,
    onSend: () -> Unit,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val moreMessagesLabel = if (item.messageCount > 1) {
        pluralStringResource(R.plurals.quick_reply_new_messages, item.messageCount, item.messageCount)
    } else {
        null
    }
    val announcement = quickReplyAnnouncement(
        title = item.title,
        text = item.latestText,
        messageCount = item.messageCount,
        moreMessagesLabel = moreMessagesLabel,
    )
    ThemedSurface(
        role = ThemedSurfaceRole.PANEL,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("quick_reply_toast_${item.conversationKey}"),
    ) {
        Column(
            modifier = Modifier.padding(
                start = densityTokens.cardPadding,
                end = densityTokens.listSpacing,
                top = densityTokens.listSpacing,
                bottom = densityTokens.cardPadding,
            ),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing / 2),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (moreMessagesLabel != null) {
                    Text(
                        text = moreMessagesLabel,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = densityTokens.listSpacing),
                    )
                }
                ThemedIconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .defaultMinSize(
                            minWidth = densityTokens.minTouchTarget,
                            minHeight = densityTokens.minTouchTarget,
                        )
                        .testTag("quick_reply_dismiss_${item.conversationKey}"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.quick_reply_dismiss),
                    )
                }
            }
            Text(
                text = item.latestText,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .padding(end = densityTokens.listSpacing)
                    .semantics {
                        liveRegion = LiveRegionMode.Polite
                        contentDescription = announcement
                    },
            )
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = densityTokens.listSpacing / 2, end = densityTokens.listSpacing),
            ) {
                val stackActions = maxWidth < QUICK_REPLY_COMPACT_STACK_THRESHOLD
                val field: @Composable (Modifier) -> Unit = { fieldModifier ->
                    ThemedTextField(
                        value = item.draft,
                        onValueChange = onDraftChange,
                        placeholder = { Text(stringResource(R.string.quick_reply_hint)) },
                        accessibilityLabel = stringResource(R.string.quick_reply_hint),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(
                            onSend = { if (canSendQuickReply(item.draft)) onSend() },
                        ),
                        modifier = fieldModifier
                            .onFocusChanged { onFocusChange(it.isFocused) }
                            .testTag("quick_reply_field_${item.conversationKey}"),
                    )
                }
                val openButton: @Composable () -> Unit = {
                    ThemedButton(
                        onClick = onOpen,
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier
                            .defaultMinSize(minHeight = densityTokens.minTouchTarget)
                            .testTag("quick_reply_open_${item.conversationKey}"),
                    ) {
                        Text(stringResource(R.string.quick_reply_open))
                    }
                }
                val sendButton: @Composable () -> Unit = {
                    ThemedButton(
                        onClick = onSend,
                        enabled = canSendQuickReply(item.draft),
                        modifier = Modifier
                            .defaultMinSize(minHeight = densityTokens.minTouchTarget)
                            .testTag("quick_reply_send_${item.conversationKey}"),
                    ) {
                        Text(stringResource(R.string.quick_reply_send))
                    }
                }
                if (stackActions) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    ) {
                        field(Modifier.fillMaxWidth())
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing, Alignment.End),
                            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        ) {
                            openButton()
                            sendButton()
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    ) {
                        field(Modifier.weight(1f))
                        openButton()
                        sendButton()
                    }
                }
            }
        }
    }
}
