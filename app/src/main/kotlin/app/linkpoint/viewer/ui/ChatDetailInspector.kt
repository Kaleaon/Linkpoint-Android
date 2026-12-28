package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.ChatDraftKey
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.worldTextInputFocus

private fun ChatDetailSelection.toChatDraftKey(): ChatDraftKey? = when (this) {
    ChatDetailSelection.Local -> ChatDraftKey.Local

    ChatDetailSelection.BrowsingImList,
    ChatDetailSelection.BrowsingGroupList,
    -> null

    is ChatDetailSelection.Im -> ChatDraftKey.Im(peerId)

    is ChatDetailSelection.Conference -> ChatDraftKey.Conference(sessionId)

    is ChatDetailSelection.Group -> ChatDraftKey.Group(groupId)
}

@Composable
internal fun ChatDetailInspector(
    host: ViewerHost,
    selectionState: NonWorldSplitSelectionState,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val chat by host.session.chat.collectAsStateWithLifecycle()
    val conferenceChat by host.session.conferenceChat.collectAsStateWithLifecycle()
    val groupChat by host.session.groupChat.collectAsStateWithLifecycle()
    val connState by host.session.state.collectAsStateWithLifecycle()
    val region by host.session.region.collectAsStateWithLifecycle()
    val nearby by host.session.nearby.collectAsStateWithLifecycle()
    val isConnected = connState == ConnectionState.CONNECTED
    val selfId = host.session.selfId
    val thread = selectionState.selectedChatThread

    if (thread is ChatDetailSelection.BrowsingImList || thread is ChatDetailSelection.BrowsingGroupList) {
        val emptyMessage = if (thread is ChatDetailSelection.BrowsingImList) {
            stringResource(R.string.chat_im_empty_message)
        } else {
            stringResource(R.string.chat_group_empty)
        }
        Column(
            modifier = modifier
                .fillMaxSize()
                .testTag("detail_inspector_chat"),
        ) {
            DetailEmptySummaryCard(
                message = emptyMessage,
                metrics = listOf(
                    stringResource(R.string.split_detail_label_region) to (region?.name ?: "—"),
                    stringResource(R.string.inventory_share_tab_nearby) to LocaleFormatters.formatInteger(nearby.size),
                ),
            )
        }
        return
    }

    val isPrimaryRenderingSelectedThread =
        (thread is ChatDetailSelection.Local && selectionState.isPrimaryLocalChatActive) ||
            (thread is ChatDetailSelection.Group && selectionState.isPrimaryGroupChatActive)
    if (isPrimaryRenderingSelectedThread) {
        val summaryTitle = when (thread) {
            is ChatDetailSelection.Group -> thread.groupName.ifBlank { "—" }
            else -> stringResource(R.string.inbound_share_dest_local_chat)
        }
        Column(
            modifier = modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .testTag("detail_inspector_chat"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.cardStackSpacing),
        ) {
            ThemedCard(modifier = Modifier.fillMaxWidth().testTag("detail_chat_summary_card")) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    Text(
                        text = summaryTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("detail_chat_thread_title"),
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.split_detail_label_region),
                        value = region?.name ?: "—",
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.inventory_share_tab_nearby),
                        value = LocaleFormatters.formatInteger(nearby.size),
                    )
                }
            }
        }
        return
    }

    val chatDraftKey = remember(thread) { thread.toChatDraftKey() ?: ChatDraftKey.Local }
    val replyDraft by remember(host, chatDraftKey) {
        host.chatDrafts.draftFlow(chatDraftKey)
    }.collectAsStateWithLifecycle()

    val threadTitle = when (thread) {
        ChatDetailSelection.Local -> stringResource(R.string.inbound_share_dest_local_chat)
        ChatDetailSelection.BrowsingImList -> stringResource(R.string.chat_im_inbox_heading)
        ChatDetailSelection.BrowsingGroupList -> stringResource(R.string.tab_groups)
        is ChatDetailSelection.Im -> thread.peerName.ifBlank { "—" }
        is ChatDetailSelection.Conference -> thread.name.ifBlank { "—" }
        is ChatDetailSelection.Group -> thread.groupName.ifBlank { "—" }
    }

    val recentMessages = remember(thread, chat, conferenceChat, groupChat, selfId) {
        selectChatDetailMessages(thread, chat, conferenceChat, groupChat, selfId)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("detail_inspector_chat"),
        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.cardStackSpacing),
        ) {
            ThemedCard(modifier = Modifier.fillMaxWidth().testTag("detail_chat_summary_card")) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    Text(
                        text = threadTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("detail_chat_thread_title"),
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.split_detail_label_region),
                        value = region?.name ?: "—",
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.inventory_share_tab_nearby),
                        value = LocaleFormatters.formatInteger(nearby.size),
                    )
                }
            }
            ThemedCard(modifier = Modifier.fillMaxWidth().testTag("detail_chat_messages_card")) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    if (recentMessages.isEmpty()) {
                        Text(
                            text = stringResource(R.string.split_detail_chat_no_messages),
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant,
                        )
                    } else {
                        recentMessages.forEach { msg ->
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing / 2),
                            ) {
                                Text(
                                    text = msg.fromName.ifBlank { "—" },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = cs.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = msg.text,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = cs.onSurface,
                                )
                            }
                        }
                    }
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = LocalShellOverlayInsets.current.calculateBottomPadding()),
            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedTextField(
                value = replyDraft,
                onValueChange = { host.chatDrafts.setDraft(chatDraftKey, it) },
                accessibilityLabel = stringResource(R.string.split_detail_chat_reply_hint),
                placeholder = { Text(stringResource(R.string.split_detail_chat_reply_hint)) },
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .worldTextInputFocus(host.worldInput)
                    .testTag("detail_chat_reply_input"),
            )
            ThemedButton(
                onClick = {
                    val text = replyDraft.trim()
                    if (text.isNotEmpty() && isConnected) {
                        when (thread) {
                            ChatDetailSelection.Local -> host.session.sendChat(text)

                            is ChatDetailSelection.Im -> host.session.sendInstantMessage(
                                toId = thread.peerId,
                                text = text,
                                peerName = thread.peerName,
                            )

                            is ChatDetailSelection.Conference -> host.session.sendConferenceChat(
                                conferenceSessionId = thread.sessionId,
                                text = text,
                            )

                            is ChatDetailSelection.Group -> host.session.sendGroupChat(
                                groupId = thread.groupId,
                                text = text,
                            )

                            ChatDetailSelection.BrowsingImList,
                            ChatDetailSelection.BrowsingGroupList,
                            -> return@ThemedButton
                        }
                        host.chatDrafts.clear(chatDraftKey)
                    }
                },
                enabled = isConnected && replyDraft.isNotBlank(),
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("detail_chat_reply_send"),
            ) {
                Text(stringResource(R.string.quick_reply_send))
            }
        }
    }
}
