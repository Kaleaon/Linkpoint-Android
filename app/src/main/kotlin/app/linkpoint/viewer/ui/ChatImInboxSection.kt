package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.ConferenceSession
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.ChatNavigationStateStore
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.ImInboxEmptyFilterState
import app.linkpoint.viewer.ui.components.ImInboxFilterBar
import app.linkpoint.viewer.ui.components.LinkpointBadge
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.MovableFoldableHeaderList
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.effectiveResponsiveMaxWidth
import app.linkpoint.viewer.ui.components.matchesConferenceInboxQuery
import app.linkpoint.viewer.ui.components.matchesConferenceInviteInboxQuery
import app.linkpoint.viewer.ui.components.matchesImInboxQuery
import java.util.UUID

@Composable
internal fun ChatImInboxSection(
    host: ViewerHost,
    chatNavigationState: ChatNavigationStateStore,
    imInboxSearchQuery: String,
    conferenceInvites: List<PendingOffer.ConferenceInvitation>,
    sortedConferences: List<ConferenceSession>,
    conferenceChat: Map<UUID, List<ConferenceChatEntry>>,
    unreadConferences: Map<UUID, Int>,
    threads: List<ImThreadSummary>,
    imsBySession: Map<UUID?, List<ChatEntry>>,
    unreadIms: Map<UUID, Int>,
    me: UUID?,
    knownNames: Map<UUID, String>,
    friends: List<Friend>,
    mutedIds: Set<UUID>,
    hideNames: Boolean,
    residentFallback: String,
    onComposeNewMessage: () -> Unit,
    onOpenImThread: (UUID, String) -> Unit,
    onCloseImThread: (UUID) -> Unit,
    modifier: Modifier = Modifier,
    compactHeaderContent: (@Composable () -> Unit)? = null,
    canShowName: (UUID?) -> Boolean = { !hideNames },
) {
    val look = LocalLinkpointLook.current
    val chatDisplayPrefs = rememberChatDisplayPrefs(host)
    val friendsById = remember(friends) { friends.associateBy { it.id } }
    val readingMeasure = effectiveResponsiveMaxWidth(maxWidth = 760.dp, lookMeasure = look.measure)
    val filteredConferenceInvites = remember(conferenceInvites, imInboxSearchQuery) {
        conferenceInvites.filter { matchesConferenceInviteInboxQuery(imInboxSearchQuery, it) }
    }
    val filteredConferences = remember(sortedConferences, conferenceChat, knownNames, imInboxSearchQuery, hideNames, canShowName, residentFallback, me) {
        sortedConferences.filter { conf ->
            val preview = conferenceChat[conf.sessionId]?.lastOrNull()?.let {
                val hideSender = hideNames && !canShowName(it.fromId)
                formatRedactedChatPreview(it.fromName, it.fromId, it.outgoing, it.text, me, hideSender, residentFallback)
            }
            matchesConferenceInboxQuery(imInboxSearchQuery, conf, knownNames, preview)
        }
    }
    val filteredThreads = remember(threads, imsBySession, me, knownNames, friends, imInboxSearchQuery) {
        threads.filter { thread ->
            val sessionKey = me?.let { Messages.imSessionId(it, thread.peerId) } ?: thread.peerId
            val displayName = resolveImThreadTitle(imsBySession[sessionKey].orEmpty(), thread.peerId, knownNames, friends)
                .takeUnless { it == "—" } ?: thread.peerName
            matchesImInboxQuery(imInboxSearchQuery, displayName, thread.peerName, thread.preview)
        }
    }
    val isFilterEmpty = imInboxSearchQuery.isNotBlank() &&
        filteredConferenceInvites.isEmpty() &&
        filteredConferences.isEmpty() &&
        filteredThreads.isEmpty()

    val inboxActionHeader: @Composable (Boolean) -> Unit = { folded ->
        val density = LocalLinkpointDensity.current
        val horizontalPad = if (folded) 0.dp else density.screenPadding
        ThemedFlowActionRow(
            modifier = Modifier
                .widthIn(max = readingMeasure)
                .fillMaxWidth()
                .padding(horizontal = horizontalPad, vertical = density.compactSpacing),
            horizontalSpacing = 8.dp,
            verticalSpacing = 8.dp,
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedSectionTitle(
                title = stringResource(R.string.chat_im_inbox_heading),
            )
            val newMessageCd = stringResource(R.string.chat_im_new_message_cd)
            ThemedButton(
                onClick = onComposeNewMessage,
                variant = ThemedButtonVariant.TONAL,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics { contentDescription = newMessageCd }
                    .testTag("im_inbox_new_message_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Add,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(density.compactSpacing))
                Text(
                    text = stringResource(R.string.chat_im_new_message),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    fun LazyListScope.imInboxItems() {
        items(filteredConferenceInvites, key = { "conf_invite_${it.id}" }) { invite ->
            ConferenceInvitationBanner(
                invite = invite,
                onJoin = {
                    host.session.acceptConferenceInvitation(invite)
                    chatNavigationState.openConference(invite.sessionId)
                },
                onDecline = { host.session.declineConferenceInvitation(invite) },
                hideNames = hideNames,
                residentFallback = residentFallback,
            )
        }
        items(filteredConferences, key = { "conf_${it.sessionId}" }) { conf ->
            val confLines = conferenceChat[conf.sessionId].orEmpty()
            val lastLine = confLines.lastOrNull()
            val unreadCount = unreadConferences[conf.sessionId] ?: 0
            val timestampText = formatInboxRowTimestamp(
                timestampMs = lastLine?.timestampMs,
                showTimestamps = chatDisplayPrefs.showChatTimestamps,
                clockDisplayMode = chatDisplayPrefs.clockDisplayMode,
            )
            val participantLabel = pluralStringResource(
                R.plurals.chat_conference_participant_count,
                conf.participantIds.size,
                conf.participantIds.size,
            )
            val previewText = lastLine?.let {
                val hideSender = hideNames && !canShowName(it.fromId)
                formatRedactedChatPreview(it.fromName, it.fromId, it.outgoing, it.text, me, hideSender, residentFallback)
            } ?: stringResource(R.string.chat_conference_tap_to_open)
            ThemedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("conference_thread_row_${conf.sessionId}"),
                onClick = {
                    host.session.markConferenceRead(conf.sessionId)
                    chatNavigationState.openConference(conf.sessionId)
                },
                contentPadding = PaddingValues(),
            ) {
                SafeListItem(
                    containerColor = Color.Transparent,
                    leadingContent = {
                        Icon(
                            imageVector = LinkpointIcons.Avatar.NearbyGroup,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    },
                    headlineContent = {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                            ) {
                                Text(
                                    text = conf.title,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                LinkpointBadge(count = unreadCount)
                            }
                            if (timestampText != null) {
                                Text(
                                    text = timestampText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("conference_thread_timestamp_${conf.sessionId}"),
                                )
                            }
                        }
                    },
                    supportingContent = {
                        Text(
                            text = "$participantLabel · $previewText",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
            }
        }
        items(filteredThreads, key = { it.peerId }) { thread ->
            val sessionKey = me?.let { Messages.imSessionId(it, thread.peerId) } ?: thread.peerId
            val threadEntries = imsBySession[sessionKey].orEmpty()
            val displayName = resolveImThreadTitle(
                threadEntries = threadEntries,
                otherId = thread.peerId,
                knownNames = knownNames,
                friends = friends,
            ).takeUnless { it == "—" } ?: thread.peerName
            val visibleName = redactPeerDisplayName(
                name = displayName,
                peerId = thread.peerId,
                selfId = me,
                hideNames = hideNames,
                residentFallback = residentFallback,
                canShowName = canShowName,
            )
            val unreadCount = unreadIms[sessionKey] ?: 0
            val blocked = thread.peerId in mutedIds
            val friend = friendsById[thread.peerId]
            val timestampText = formatInboxRowTimestamp(
                timestampMs = thread.lastTimestampMs,
                showTimestamps = chatDisplayPrefs.showChatTimestamps,
                clockDisplayMode = chatDisplayPrefs.clockDisplayMode,
            )
            val lp = LocalLinkpoint.current
            ThemedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("im_thread_row_${thread.peerId}"),
                onClick = { onOpenImThread(thread.peerId, displayName) },
                contentPadding = PaddingValues(),
            ) {
                val contentCs = MaterialTheme.colorScheme
                SafeListItem(
                    containerColor = Color.Transparent,
                    leadingContent = {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .testTag("im_thread_avatar_${thread.peerId}"),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(LocalLinkpointLook.current.badgeShape)
                                    .background(contentCs.surfaceContainerHigh),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Avatar.ResidentRound,
                                    contentDescription = null,
                                    tint = contentCs.onSurfaceVariant,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                            if (blocked || friend != null) {
                                val markerColor = when {
                                    blocked -> contentCs.error
                                    friend?.online == true -> lp.ok
                                    else -> contentCs.outlineVariant
                                }
                                val markerCd = stringResource(
                                    when {
                                        blocked -> R.string.social_people_badge_blocked
                                        friend?.online == true -> R.string.presence_status_online
                                        else -> R.string.presence_status_offline
                                    },
                                )
                                val markerTag = when {
                                    blocked -> "im_thread_presence_blocked_${thread.peerId}"
                                    friend?.online == true -> "im_thread_presence_online_${thread.peerId}"
                                    else -> "im_thread_presence_offline_${thread.peerId}"
                                }
                                RadarMarkerIcon(
                                    kind = if (blocked) RadarMarkerKind.BLOCKED else RadarMarkerKind.FRIEND,
                                    color = markerColor,
                                    outlineColor = if (blocked) contentCs.error else contentCs.onSurfaceVariant,
                                    filled = friend?.online == true,
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .semantics { contentDescription = markerCd }
                                        .testTag(markerTag),
                                )
                            }
                        }
                    },
                    headlineContent = {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                            ) {
                                Text(
                                    text = if (blocked) {
                                        stringResource(R.string.social_chat_peer_blocked_label, LocaleFormatters.isolateBidi(visibleName))
                                    } else {
                                        visibleName
                                    },
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                LinkpointBadge(count = unreadCount)
                                if (thread.hasPendingLure) {
                                    val lureCd = stringResource(R.string.social_chat_teleport_offer)
                                    ThemedSurface(
                                        role = ThemedSurfaceRole.BADGE,
                                        containerColor = contentCs.secondaryContainer,
                                        borderColor = contentCs.secondary,
                                        modifier = Modifier
                                            .semantics(mergeDescendants = true) {
                                                contentDescription = lureCd
                                            }
                                            .testTag("im_thread_lure_badge_${thread.peerId}"),
                                    ) {
                                        Text(
                                            text = stringResource(R.string.social_chat_im_pending_tp_badge),
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = contentCs.onSecondaryContainer,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(
                                                horizontal = LocalLinkpointLook.current.densityTokens.compactSpacing,
                                                vertical = LocalLinkpointLook.current.densityTokens.microSpacing,
                                            ),
                                        )
                                    }
                                }
                            }
                            if (timestampText != null) {
                                Text(
                                    text = timestampText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = contentCs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("im_thread_timestamp_${thread.peerId}"),
                                )
                            }
                        }
                    },
                    supportingContent = {
                        Text(
                            text = thread.preview.ifBlank {
                                stringResource(R.string.social_chat_tap_to_open_conversation)
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    trailingContent = {
                        ThemedIconButton(
                            onClick = { onCloseImThread(thread.peerId) },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("im_thread_close_row_${thread.peerId}"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Close,
                                contentDescription = stringResource(R.string.chat_im_close_thread_cd, LocaleFormatters.isolateBidi(visibleName)),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    },
                )
            }
        }
    }

    val listState = rememberLazyListState()
    BoxWithConstraints(modifier = modifier) {
        val effectiveFontScale = currentEffectiveFontScale()
        val foldHeaderIntoList = compactHeaderContent != null ||
            shouldFoldSearchFilterHeaderIntoList(availableHeight = maxHeight, effectiveFontScale = effectiveFontScale)
        MovableFoldableHeaderList(
            foldHeaderIntoList = foldHeaderIntoList,
            headerContent = { folded ->
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = if (folded) Arrangement.spacedBy(look.cardStackSpacing) else Arrangement.Top,
                ) {
                    inboxActionHeader(folded)
                    ImInboxFilterBar(
                        query = imInboxSearchQuery,
                        onQueryChange = chatNavigationState::setImInboxSearchQuery,
                        worldInput = host.worldInput,
                        modifier = if (folded) Modifier else Modifier.widthIn(max = readingMeasure),
                        horizontalPadding = if (folded) 0.dp else LocalLinkpointDensity.current.screenPadding,
                    )
                }
            },
            modifier = Modifier.fillMaxSize(),
            headerKey = "im_inbox_header_and_filter_bar",
            listState = listState,
            listModifier = {
                Modifier
                    .widthIn(max = readingMeasure)
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("im_inbox_list")
            },
            contentPadding = look.densityTokens.screenContentPadding.withShellOverlayBottom(),
            verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
            columnHorizontalAlignment = Alignment.CenterHorizontally,
            leadingListContent = if (compactHeaderContent != null) {
                {
                    item(key = "im_inbox_top_chrome") {
                        compactHeaderContent()
                    }
                }
            } else {
                null
            },
        ) {
            if (isFilterEmpty) {
                item(key = "im_inbox_empty_filter_state") {
                    ImInboxEmptyFilterState(
                        query = imInboxSearchQuery,
                        onReset = { chatNavigationState.setImInboxSearchQuery("") },
                        modifier = if (foldHeaderIntoList) Modifier else Modifier.fillParentMaxHeight(),
                    )
                }
            } else {
                imInboxItems()
            }
        }
    }
}
