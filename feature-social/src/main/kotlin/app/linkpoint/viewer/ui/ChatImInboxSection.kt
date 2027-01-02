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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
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
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.ClockDisplayMode
import app.linkpoint.viewer.data.ImInboxTriageSnapshot
import app.linkpoint.viewer.data.ImMessageBookmark
import app.linkpoint.viewer.data.ImSnoozePreset
import app.linkpoint.viewer.data.ImThreadSnooze
import app.linkpoint.viewer.data.computeImSnoozeUntilMs
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ImInboxEmptyFilterState
import app.linkpoint.viewer.ui.components.ImInboxFilterBar
import app.linkpoint.viewer.ui.components.LinkpointBadge
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.MovableFoldableHeaderList
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.effectiveResponsiveMaxWidth
import app.linkpoint.viewer.ui.components.matchesConferenceInboxQuery
import app.linkpoint.viewer.ui.components.matchesConferenceInviteInboxQuery
import app.linkpoint.viewer.ui.components.matchesImInboxQuery
import kotlinx.coroutines.delay
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

private data class SnoozePickerTarget(
    val peerId: UUID,
    val displayName: String,
    val visibleName: String,
    val preview: String,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatImInboxSection(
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
    triageSnapshot: ImInboxTriageSnapshot = ImInboxTriageSnapshot.EMPTY,
    selectedFilter: ImInboxFilter = ImInboxFilter.ALL,
    onSelectFilter: (ImInboxFilter) -> Unit = chatNavigationState::setImInboxFilter,
    onTogglePin: (UUID) -> Unit = { val _ = host.imInboxTriage.togglePin(it) },
    onSnoozeThread: (UUID, String, String, Long) -> Unit = { peerId, peerName, preview, untilMs ->
        val _ = host.imInboxTriage.snoozeThread(
            peerId = peerId,
            peerName = peerName,
            preview = preview,
            snoozeUntilMs = untilMs,
        )
    },
    onUnsnoozeThread: (UUID) -> Unit = { val _ = host.imInboxTriage.unsnoozeThread(it) },
    onRemoveBookmark: (String) -> Unit = { val _ = host.imInboxTriage.removeBookmark(it) },
    onOpenBookmarkSlurl: (String, String) -> Unit = { uri, sender ->
        host.handleViewerUri(uri, sourceLabel = sender)
    },
    clockMs: () -> Long = System::currentTimeMillis,
) {
    val look = LocalLinkpointLook.current
    val chatDisplayPrefs = rememberChatDisplayPrefs(host)
    val friendsById = remember(friends) { friends.associateBy { it.id } }
    val readingMeasure = effectiveResponsiveMaxWidth(maxWidth = 760.dp, lookMeasure = look.measure)
    var snoozePickerTarget by remember { mutableStateOf<SnoozePickerTarget?>(null) }

    val nowMs = remember(triageSnapshot) { clockMs() }
    val activeSnoozes = remember(triageSnapshot, nowMs) { triageSnapshot.activeSnoozes(nowMs) }
    val nextSnoozeExpiryMs = remember(activeSnoozes) {
        activeSnoozes.values.minOfOrNull { it.snoozeUntilMs }
    }
    LaunchedEffect(nextSnoozeExpiryMs) {
        val targetMs = nextSnoozeExpiryMs ?: return@LaunchedEffect
        val waitMs = (targetMs - clockMs()).coerceAtLeast(1L)
        delay(waitMs)
        val _ = host.imInboxTriage.expireDueSnoozes()
    }

    val mergedThreads = remember(threads, activeSnoozes, residentFallback) {
        mergeThreadsWithActiveSnoozes(threads, activeSnoozes, residentFallback)
    }
    val unreadByPeerId = remember(mergedThreads, unreadIms, me) {
        mergedThreads.associate { thread ->
            val sessionKey = me?.let { Messages.imSessionId(it, thread.peerId) } ?: thread.peerId
            thread.peerId to (unreadIms[sessionKey] ?: 0)
        }
    }

    val unreadFilterCount = remember(mergedThreads, activeSnoozes, unreadByPeerId, sortedConferences, unreadConferences) {
        val unreadThreads = mergedThreads.count { thread ->
            thread.peerId !in activeSnoozes && (unreadByPeerId[thread.peerId] ?: 0) > 0
        }
        val unreadConfs = sortedConferences.count { (unreadConferences[it.sessionId] ?: 0) > 0 }
        unreadThreads + unreadConfs
    }
    val pinnedFilterCount = remember(mergedThreads, triageSnapshot.pinnedThreads) {
        mergedThreads.count { it.peerId in triageSnapshot.pinnedThreads }
    }
    val snoozedFilterCount = activeSnoozes.size
    val savedFilterCount = triageSnapshot.bookmarks.size

    val filteredConferenceInvites = remember(conferenceInvites, imInboxSearchQuery, selectedFilter) {
        if (selectedFilter != ImInboxFilter.ALL) {
            emptyList()
        } else {
            conferenceInvites.filter { matchesConferenceInviteInboxQuery(imInboxSearchQuery, it) }
        }
    }
    val filteredConferences = remember(
        sortedConferences,
        conferenceChat,
        knownNames,
        imInboxSearchQuery,
        hideNames,
        canShowName,
        residentFallback,
        me,
        selectedFilter,
        unreadConferences,
    ) {
        when (selectedFilter) {
            ImInboxFilter.ALL -> sortedConferences
            ImInboxFilter.UNREAD -> sortedConferences.filter { (unreadConferences[it.sessionId] ?: 0) > 0 }
            ImInboxFilter.PINNED, ImInboxFilter.SNOOZED, ImInboxFilter.SAVED -> emptyList()
        }.filter { conf ->
            val preview = conferenceChat[conf.sessionId]?.lastOrNull()?.let {
                val hideSender = hideNames && !canShowName(it.fromId)
                formatRedactedChatPreview(it.fromName, it.fromId, it.outgoing, it.text, me, hideSender, residentFallback)
            }
            matchesConferenceInboxQuery(imInboxSearchQuery, conf, knownNames, preview)
        }
    }
    val queryMatchedThreads = remember(mergedThreads, imsBySession, me, knownNames, friends, imInboxSearchQuery) {
        mergedThreads.filter { thread ->
            val sessionKey = me?.let { Messages.imSessionId(it, thread.peerId) } ?: thread.peerId
            val displayName = resolveImThreadTitle(imsBySession[sessionKey].orEmpty(), thread.peerId, knownNames, friends)
                .takeUnless { it == "—" } ?: thread.peerName
            matchesImInboxQuery(imInboxSearchQuery, displayName, thread.peerName, thread.preview)
        }
    }
    val partitionedThreads = remember(queryMatchedThreads, triageSnapshot, selectedFilter, unreadByPeerId, nowMs) {
        partitionImInboxThreads(
            threads = queryMatchedThreads,
            triage = triageSnapshot,
            selectedFilter = selectedFilter,
            unreadByPeerId = unreadByPeerId,
            nowMs = nowMs,
        )
    }
    val filteredBookmarks = remember(triageSnapshot.bookmarks, imInboxSearchQuery, hideNames, canShowName, selectedFilter) {
        if (selectedFilter == ImInboxFilter.SAVED) {
            filterImBookmarks(triageSnapshot.bookmarks, imInboxSearchQuery, hideNames, canShowName)
        } else {
            emptyList()
        }
    }

    val isFilterEmpty = when (selectedFilter) {
        ImInboxFilter.SAVED -> filteredBookmarks.isEmpty()

        ImInboxFilter.ALL -> imInboxSearchQuery.isNotBlank() &&
            filteredConferenceInvites.isEmpty() &&
            filteredConferences.isEmpty() &&
            partitionedThreads.isEmpty

        ImInboxFilter.UNREAD -> filteredConferences.isEmpty() && partitionedThreads.isEmpty

        ImInboxFilter.PINNED, ImInboxFilter.SNOOZED -> partitionedThreads.isEmpty
    }
    val emptyMessageOverride = if (imInboxSearchQuery.isBlank()) {
        when (selectedFilter) {
            ImInboxFilter.ALL -> null
            ImInboxFilter.UNREAD -> stringResource(FeatureSocialR.string.chat_im_empty_unread)
            ImInboxFilter.PINNED -> stringResource(FeatureSocialR.string.chat_im_empty_pinned)
            ImInboxFilter.SNOOZED -> stringResource(FeatureSocialR.string.chat_im_empty_snoozed)
            ImInboxFilter.SAVED -> stringResource(FeatureSocialR.string.chat_im_empty_saved)
        }
    } else {
        null
    }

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
                title = stringResource(FeatureSocialR.string.chat_im_inbox_heading),
            )
            val newMessageCd = stringResource(FeatureSocialR.string.chat_im_new_message_cd)
            ThemedButton(
                onClick = onComposeNewMessage,
                variant = ThemedButtonVariant.TONAL,
                // ui-audio-quiet: opens new IM modal sheet which emits DRAWER_OPEN
                playInteractionSound = false,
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
                    text = stringResource(FeatureSocialR.string.chat_im_new_message),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    fun LazyListScope.imThreadRows(
        rows: List<ImThreadSummary>,
        keyPrefix: String,
    ) {
        items(rows, key = { "$keyPrefix:${it.peerId}" }) { thread ->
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
            val isPinned = thread.peerId in triageSnapshot.pinnedThreads
            val snooze = activeSnoozes[thread.peerId]
            val snoozeBadgeText = snooze?.let { active ->
                val formatted = formatSnoozeBadgeTime(
                    snoozeUntilMs = active.snoozeUntilMs,
                    nowMs = nowMs,
                    clockDisplayMode = chatDisplayPrefs.clockDisplayMode,
                )
                stringResource(FeatureSocialR.string.chat_im_snooze_badge, formatted)
            }
            ImInboxThreadRowCard(
                thread = thread,
                visibleName = visibleName,
                unreadCount = unreadCount,
                blocked = blocked,
                friend = friend,
                timestampText = timestampText,
                isPinned = isPinned,
                snooze = snooze,
                snoozeBadgeText = snoozeBadgeText,
                onOpen = { onOpenImThread(thread.peerId, displayName) },
                onTogglePin = { onTogglePin(thread.peerId) },
                onRequestSnooze = {
                    snoozePickerTarget = SnoozePickerTarget(
                        peerId = thread.peerId,
                        displayName = displayName,
                        visibleName = visibleName,
                        preview = thread.preview,
                    )
                },
                onUnsnooze = { onUnsnoozeThread(thread.peerId) },
                onClose = { onCloseImThread(thread.peerId) },
            )
        }
    }

    fun LazyListScope.imInboxItems() {
        if (selectedFilter == ImInboxFilter.SAVED) {
            item(key = "im_inbox_section_saved") {
                InboxGroupHeader(
                    title = stringResource(FeatureSocialR.string.chat_im_section_saved),
                    icon = LinkpointIcons.World.Bookmark,
                    testTag = "im_inbox_section_saved",
                )
            }
            items(filteredBookmarks, key = { "bookmark:${it.id}" }) { bookmark ->
                ImBookmarkRowCard(
                    bookmark = bookmark,
                    selfId = me,
                    hideNames = hideNames,
                    residentFallback = residentFallback,
                    canShowName = canShowName,
                    showTimestamps = chatDisplayPrefs.showChatTimestamps,
                    clockDisplayMode = chatDisplayPrefs.clockDisplayMode,
                    onOpenThread = bookmark.peerId?.let { peerId ->
                        { onOpenImThread(peerId, bookmark.peerName) }
                    },
                    onOpenSlurl = { slurl, visibleSender -> onOpenBookmarkSlurl(slurl, visibleSender) },
                    onRemove = { onRemoveBookmark(bookmark.id) },
                )
            }
            return
        }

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
                FeatureSocialR.plurals.chat_conference_participant_count,
                conf.participantIds.size,
                conf.participantIds.size,
            )
            val previewText = lastLine?.let {
                val hideSender = hideNames && !canShowName(it.fromId)
                formatRedactedChatPreview(it.fromName, it.fromId, it.outgoing, it.text, me, hideSender, residentFallback)
            } ?: stringResource(FeatureSocialR.string.chat_conference_tap_to_open)
            ConferenceThreadRowCard(
                sessionId = conf.sessionId,
                title = conf.title,
                unreadCount = unreadCount,
                timestampText = timestampText,
                participantLabel = participantLabel,
                previewText = previewText,
                onClick = {
                    host.session.markConferenceRead(conf.sessionId)
                    chatNavigationState.openConference(conf.sessionId)
                },
            )
        }
        if (partitionedThreads.pinnedThreads.isNotEmpty()) {
            item(key = "im_inbox_section_pinned") {
                InboxGroupHeader(
                    title = stringResource(FeatureSocialR.string.chat_im_section_pinned),
                    icon = LinkpointIcons.Action.Pin,
                    testTag = "im_inbox_section_pinned",
                )
            }
            imThreadRows(partitionedThreads.pinnedThreads, keyPrefix = "pinned")
        }
        if (partitionedThreads.recentThreads.isNotEmpty()) {
            if (selectedFilter == ImInboxFilter.SNOOZED) {
                item(key = "im_inbox_section_snoozed") {
                    InboxGroupHeader(
                        title = stringResource(FeatureSocialR.string.chat_im_section_snoozed),
                        icon = LinkpointIcons.Status.PresenceAway,
                        testTag = "im_inbox_section_snoozed",
                    )
                }
            } else if (partitionedThreads.pinnedThreads.isNotEmpty()) {
                item(key = "im_inbox_section_recent") {
                    InboxGroupHeader(
                        title = stringResource(FeatureSocialR.string.chat_im_section_recent),
                        icon = null,
                        testTag = "im_inbox_section_recent",
                    )
                }
            }
            imThreadRows(partitionedThreads.recentThreads, keyPrefix = "recent")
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
                        selectedFilter = selectedFilter,
                        onSelectFilter = onSelectFilter,
                        unreadCount = unreadFilterCount,
                        pinnedCount = pinnedFilterCount,
                        snoozedCount = snoozedFilterCount,
                        savedCount = savedFilterCount,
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
                        onReset = {
                            chatNavigationState.setImInboxSearchQuery("")
                            onSelectFilter(ImInboxFilter.ALL)
                        },
                        emptyMessageOverride = emptyMessageOverride,
                        modifier = if (foldHeaderIntoList) Modifier else Modifier.fillParentMaxHeight(),
                    )
                }
            } else {
                imInboxItems()
            }
        }
    }

    snoozePickerTarget?.let { target ->
        ImSnoozePresetSheet(
            target = target,
            nowMs = clockMs(),
            clockDisplayMode = chatDisplayPrefs.clockDisplayMode,
            onSelectPreset = { preset ->
                val now = clockMs()
                val untilMs = computeImSnoozeUntilMs(preset, now)
                onSnoozeThread(target.peerId, target.displayName, target.preview, untilMs)
                snoozePickerTarget = null
            },
            onDismiss = { snoozePickerTarget = null },
        )
    }
}

@Composable
private fun ConferenceThreadRowCard(
    sessionId: UUID,
    title: String,
    unreadCount: Int,
    timestampText: String?,
    participantLabel: String,
    previewText: String,
    onClick: () -> Unit,
) {
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("conference_thread_row_$sessionId"),
        onClick = onClick,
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
                            text = title,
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
                            modifier = Modifier.testTag("conference_thread_timestamp_$sessionId"),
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

@Composable
private fun InboxGroupHeader(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector?,
    testTag: String,
) {
    val density = LocalLinkpointDensity.current
    val layout = LocalLinkpointLayout.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = density.compactSpacing, bottom = density.microSpacing)
            .semantics { heading() }
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
        Text(
            text = if (layout.uppercaseHeaders) title.uppercase(Locale.getDefault()) else title,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ImInboxThreadRowCard(
    thread: ImThreadSummary,
    visibleName: String,
    unreadCount: Int,
    blocked: Boolean,
    friend: Friend?,
    timestampText: String?,
    isPinned: Boolean,
    snooze: ImThreadSnooze?,
    snoozeBadgeText: String?,
    onOpen: () -> Unit,
    onTogglePin: () -> Unit,
    onRequestSnooze: () -> Unit,
    onUnsnooze: () -> Unit,
    onClose: () -> Unit,
) {
    val lp = LocalLinkpoint.current
    var menuExpanded by remember(thread.peerId) { mutableStateOf(false) }
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("im_thread_row_${thread.peerId}"),
        onClick = onOpen,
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
                                blocked -> FeatureSocialR.string.social_people_badge_blocked
                                friend?.online == true -> FeatureSocialR.string.presence_status_online
                                else -> FeatureSocialR.string.presence_status_offline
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
                                stringResource(FeatureSocialR.string.social_chat_peer_blocked_label, LocaleFormatters.isolateBidi(visibleName))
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
                            val lureCd = stringResource(FeatureSocialR.string.social_chat_teleport_offer)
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
                                    text = stringResource(FeatureSocialR.string.social_chat_im_pending_tp_badge),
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
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                    Text(
                        text = thread.preview.ifBlank {
                            stringResource(FeatureSocialR.string.social_chat_tap_to_open_conversation)
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (snoozeBadgeText != null) {
                        ThemedSurface(
                            role = ThemedSurfaceRole.BADGE,
                            containerColor = contentCs.tertiaryContainer,
                            borderColor = contentCs.tertiary,
                            modifier = Modifier
                                .semantics(mergeDescendants = true) {}
                                .testTag("im_thread_snooze_badge_${thread.peerId}"),
                        ) {
                            Row(
                                modifier = Modifier.padding(
                                    horizontal = LocalLinkpointLook.current.densityTokens.compactSpacing,
                                    vertical = LocalLinkpointLook.current.densityTokens.microSpacing,
                                ),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Status.PresenceAway,
                                    contentDescription = null,
                                    tint = contentCs.onTertiaryContainer,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = snoozeBadgeText,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = contentCs.onTertiaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            },
            trailingContent = {
                Box {
                    ThemedIconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("im_thread_menu_row_${thread.peerId}"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.MoreVertical,
                            contentDescription = stringResource(
                                FeatureSocialR.string.chat_im_row_more_cd,
                                LocaleFormatters.isolateBidi(visibleName),
                            ),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    ThemedDropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                        modifier = Modifier.testTag("im_thread_menu_${thread.peerId}"),
                    ) {
                        ThemedDropdownMenuItem(
                            text = {
                                Text(
                                    stringResource(
                                        if (isPinned) FeatureSocialR.string.chat_im_action_unpin else FeatureSocialR.string.chat_im_action_pin,
                                    ),
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Pin,
                                    contentDescription = null,
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onTogglePin()
                            },
                            sound = if (isPinned) UiInteractionSound.TOGGLE_OFF else UiInteractionSound.TOGGLE_ON,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("im_thread_pin_row_${thread.peerId}"),
                        )
                        ThemedDropdownMenuItem(
                            text = {
                                Text(
                                    stringResource(
                                        if (snooze != null) FeatureSocialR.string.chat_im_action_unsnooze else FeatureSocialR.string.chat_im_action_snooze,
                                    ),
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = LinkpointIcons.Status.PresenceAway,
                                    contentDescription = null,
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                if (snooze != null) {
                                    onUnsnooze()
                                } else {
                                    onRequestSnooze()
                                }
                            },
                            playInteractionSound = snooze != null,
                            sound = if (snooze != null) UiInteractionSound.TOGGLE_OFF else UiInteractionSound.BUTTON_TAP,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("im_thread_snooze_row_${thread.peerId}"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(FeatureSocialR.string.chat_im_action_close)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Close,
                                    contentDescription = null,
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onClose()
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("im_thread_close_row_${thread.peerId}"),
                        )
                    }
                }
            },
        )
    }
}

@Composable
private fun ImBookmarkRowCard(
    bookmark: ImMessageBookmark,
    selfId: UUID?,
    hideNames: Boolean,
    residentFallback: String,
    canShowName: (UUID?) -> Boolean,
    showTimestamps: Boolean,
    clockDisplayMode: ClockDisplayMode,
    onOpenThread: (() -> Unit)?,
    onOpenSlurl: (String, String) -> Unit,
    onRemove: () -> Unit,
) {
    val density = LocalLinkpointDensity.current
    val visibleSender = redactPeerDisplayName(
        name = bookmark.senderName.ifBlank { bookmark.peerName },
        peerId = bookmark.senderId ?: bookmark.peerId,
        selfId = selfId,
        hideNames = hideNames,
        residentFallback = residentFallback,
        canShowName = canShowName,
    )
    val timestampText = formatInboxRowTimestamp(
        timestampMs = bookmark.timestampMs.takeIf { it > 0L } ?: bookmark.savedAtMs,
        showTimestamps = showTimestamps,
        clockDisplayMode = clockDisplayMode,
    )
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("im_bookmark_row_${bookmark.id}"),
        onClick = onOpenThread,
    ) {
        val cs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.World.Bookmark,
                        contentDescription = null,
                        tint = cs.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = visibleSender,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (timestampText != null) {
                    Text(
                        text = timestampText,
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Text(
                text = bookmark.bodyText,
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurface,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            ThemedFlowActionRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalSpacing = density.compactSpacing,
                verticalSpacing = density.compactSpacing,
            ) {
                if (onOpenThread != null) {
                    ThemedButton(
                        onClick = onOpenThread,
                        variant = ThemedButtonVariant.TONAL,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("im_bookmark_open_${bookmark.id}"),
                    ) {
                        Text(
                            text = stringResource(FeatureSocialR.string.chat_im_bookmark_open_thread),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                val slurl = bookmark.slurl?.takeIf { it.isNotBlank() }
                if (slurl != null) {
                    ThemedButton(
                        onClick = { onOpenSlurl(slurl, visibleSender) },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("im_bookmark_slurl_${bookmark.id}"),
                    ) {
                        Text(
                            text = stringResource(FeatureSocialR.string.chat_im_bookmark_open_slurl),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                ThemedIconButton(
                    onClick = onRemove,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("im_bookmark_remove_${bookmark.id}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = stringResource(
                            FeatureSocialR.string.chat_im_bookmark_remove_cd,
                            LocaleFormatters.isolateBidi(visibleSender),
                        ),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ImSnoozePresetSheet(
    target: SnoozePickerTarget,
    nowMs: Long,
    clockDisplayMode: ClockDisplayMode,
    onSelectPreset: (ImSnoozePreset) -> Unit,
    onDismiss: () -> Unit,
) {
    val density = LocalLinkpointDensity.current
    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(FeatureSocialR.string.chat_im_snooze_sheet_title, LocaleFormatters.isolateBidi(target.visibleName)),
        subtitle = stringResource(FeatureSocialR.string.chat_im_snooze_sheet_subtitle),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        modifier = Modifier.testTag("im_snooze_picker_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = density.listSpacing),
            verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            for (preset in ImSnoozePreset.entries) {
                val labelRes = when (preset) {
                    ImSnoozePreset.ONE_HOUR -> FeatureSocialR.string.chat_im_snooze_preset_1h
                    ImSnoozePreset.THREE_HOURS -> FeatureSocialR.string.chat_im_snooze_preset_3h
                    ImSnoozePreset.TONIGHT -> FeatureSocialR.string.chat_im_snooze_preset_tonight
                    ImSnoozePreset.TOMORROW -> FeatureSocialR.string.chat_im_snooze_preset_tomorrow
                }
                val computedUntilMs = remember(preset, nowMs) {
                    computeImSnoozeUntilMs(preset, nowMs)
                }
                val formattedTime = remember(computedUntilMs, nowMs, clockDisplayMode) {
                    formatSnoozeBadgeTime(computedUntilMs, nowMs, clockDisplayMode)
                }
                ThemedButton(
                    onClick = { onSelectPreset(preset) },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("im_snooze_preset_${preset.wireKey}"),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Status.PresenceAway,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = stringResource(labelRes),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = formattedTime,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
