package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.OutboundChatTarget
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.NoticeAttachmentState
import app.linkpoint.viewer.BackgroundNotificationManager
import app.linkpoint.viewer.ChatConversationKey
import app.linkpoint.viewer.ChatDraftKey
import app.linkpoint.viewer.ChatNavigationStateStore
import app.linkpoint.viewer.KeywordAlertMatcher
import app.linkpoint.viewer.KeywordAlertScope
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.chat.ChatTranslationController
import app.linkpoint.viewer.clipChatMessageToEvidenceLocker
import app.linkpoint.viewer.data.GroupChatSilenceState
import app.linkpoint.viewer.data.GroupNotificationDeliveryMode
import app.linkpoint.viewer.data.GroupSilenceRule
import app.linkpoint.viewer.data.PersistedGroupSilence
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.ui.components.AdaptiveActionItem
import app.linkpoint.viewer.ui.components.AdaptiveHeaderActionBar
import app.linkpoint.viewer.ui.components.InlineTranscriptSearchBar
import app.linkpoint.viewer.ui.components.LinkpointBadge
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.MovableListDetailContainer
import app.linkpoint.viewer.ui.components.PredictiveBackContentHost
import app.linkpoint.viewer.ui.components.ResponsiveLazyColumn
import app.linkpoint.viewer.ui.components.ResponsiveReadingChromeContainer
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.TranscriptSearchHeaderButton
import app.linkpoint.viewer.ui.components.chatAnnouncementLabels
import app.linkpoint.viewer.ui.components.effectiveResponsiveMaxWidth
import app.linkpoint.viewer.ui.components.linkpointHeaderTitleSemantics
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberPersistedTranscriptSearchState
import app.linkpoint.viewer.ui.components.transcriptSearchKeyShortcuts
import kotlinx.coroutines.delay
import java.util.Locale
import java.util.UUID

/**
 * Dedicated group chat sessions tab (`Local` / `Messages` / `Groups`).
 * Starts group sessions lazily on demand when a group conversation is opened, keeps group
 * messages separate from direct 1-to-1 resident IMs, and exposes the session's group notices
 * and active participant roster.
 */
@Composable
internal fun GroupsChat(
    host: ViewerHost,
    groupTarget: Pair<UUID, String>?,
    isConnected: Boolean,
    chatNavigationState: ChatNavigationStateStore = host.chatNavigationState,
    consumeHostTargets: Boolean = true,
    targetVersion: Int = 0,
    clearNotificationOnOpen: Boolean = true,
    onOpenFullLog: (() -> Unit)? = null,
    onSearchOlderLogs: ((channelKey: String, query: String) -> Unit)? = null,
    onActiveGroupChanged: ((String?) -> Unit)? = null,
    onActiveConversationChanged: ((String?) -> Unit)? = null,
    onActiveGroupIdChanged: ((UUID?) -> Unit)? = null,
    onThreadOpenChanged: ((Boolean) -> Unit)? = null,
    onSendIm: ((id: UUID, name: String) -> Unit)? = null,
) {
    val disconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
    val chatLogsEnabled by host.chatLogsEnabled.collectAsStateWithLifecycle()
    val groups by host.session.groups.collectAsStateWithLifecycle()
    val groupChat by host.session.groupChat.collectAsStateWithLifecycle()
    val activeSessions by host.session.activeGroupSessions.collectAsStateWithLifecycle()
    val groupNotices by host.session.groupNotices.collectAsStateWithLifecycle()
    val chatUnread by host.session.chatUnreadState.collectAsStateWithLifecycle()
    val mutedIds by host.session.mutedIds.collectAsStateWithLifecycle()
    val groupNoticeTarget by host.groupNoticeTarget.collectAsStateWithLifecycle()
    val unreadGroups = chatUnread.groupCounts
    val unreadGroupNotices by host.session.unreadGroupNoticeCounts.collectAsStateWithLifecycle()
    val groupSilenceState by host.groupChatSilence.collectAsStateWithLifecycle()
    val groupRulesState by host.groupNotificationRules.collectAsStateWithLifecycle()
    var silenceClockMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(groupSilenceState) {
        while (true) {
            val now = System.currentTimeMillis()
            silenceClockMs = now
            val nextExpiry = groupSilenceState.persisted.values
                .filterIsInstance<PersistedGroupSilence.SnoozedUntil>()
                .map { it.expiresAtMs }
                .filter { it > now }
                .minOrNull()
                ?: break
            val waitMs = minOf(nextExpiry - now + 50L, 30_000L).coerceAtLeast(1_000L)
            delay(waitMs)
        }
    }

    val chatAnnounceLabels = chatAnnouncementLabels()
    val residentFallback = stringResource(R.string.social_people_radar_legend_resident)
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val hideNames = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canShowNames()
    }

    val chatNavState by chatNavigationState.state.collectAsStateWithLifecycle()
    val openGroupId = chatNavState.activeGroup?.groupId
    val openGroupName = chatNavState.activeGroup?.groupName.orEmpty()

    LaunchedEffect(groupTarget, targetVersion, chatNavigationState) {
        groupTarget?.let { (gid, gname) ->
            chatNavigationState.openGroup(gid, gname)
            if (consumeHostTargets) host.groupTarget.value = null
        }
    }
    LaunchedEffect(openGroupId, openGroupName) {
        val label = if (openGroupId != null) openGroupName.takeIf { it.isNotBlank() } else null
        onActiveGroupChanged?.invoke(label)
    }
    LaunchedEffect(openGroupId, onActiveGroupIdChanged) {
        onActiveGroupIdChanged?.invoke(openGroupId)
    }
    LaunchedEffect(openGroupId, clearNotificationOnOpen) {
        if (clearNotificationOnOpen) {
            openGroupId?.let { host.backgroundNotifications.clearGroupChat(it) }
        }
    }
    LaunchedEffect(openGroupId, onActiveConversationChanged) {
        val activeKey = openGroupId?.let { BackgroundNotificationManager.groupChatKey(it) }
        onActiveConversationChanged?.invoke(activeKey)
    }
    val hasOpenGroup = openGroupId != null
    LaunchedEffect(hasOpenGroup, onThreadOpenChanged) {
        onThreadOpenChanged?.invoke(hasOpenGroup)
    }
    DisposableEffect(onThreadOpenChanged) {
        onDispose {
            onThreadOpenChanged?.invoke(false)
        }
    }
    DisposableEffect(onActiveConversationChanged) {
        onDispose { onActiveConversationChanged?.invoke(null) }
    }

    val allGroups = remember(groups, groupChat, activeSessions, groupNotices) {
        val byId = LinkedHashMap<UUID, GroupInfo>()
        groups.forEach { byId[it.id] = it }
        (activeSessions + groupChat.keys + groupNotices.map { it.groupId }).forEach { extraId ->
            if (!byId.containsKey(extraId)) {
                val fallbackName = groupNotices.firstOrNull { it.groupId == extraId }?.groupName ?: "—"
                byId[extraId] = GroupInfo(extraId, fallbackName, acceptNotices = true)
            }
        }
        byId.values.toList()
    }

    val groupSearchQuery = chatNavState.groupSearchQuery
    val groupSortMode = chatNavState.groupSortMode

    val groupsLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val groupsActiveLocale = LocalConfiguration.current.locales.get(0)
        ?: LocaleFormatters.defaultLocale()
    val displayedGroups = remember(
        allGroups,
        groupSearchQuery,
        groupSortMode,
        activeSessions,
        groupChat,
        groupNotices,
        unreadGroups,
        unreadGroupNotices,
        groupsLocaleTags,
        groupsActiveLocale,
    ) {
        GroupListSortFilter.filterAndSort(
            groups = allGroups,
            query = groupSearchQuery,
            sortMode = groupSortMode,
            activeSessions = activeSessions,
            groupChat = groupChat,
            groupNotices = groupNotices,
            unreadChatCounts = unreadGroups,
            unreadNoticeCounts = unreadGroupNotices,
            locale = groupsActiveLocale,
        )
    }

    val gid = openGroupId
    val look = LocalLinkpointLook.current

    Column(Modifier.fillMaxSize()) {
        GroupChatLiveRegionAnnouncer(
            groupChat = groupChat,
            groups = groups,
            mutedIds = mutedIds,
            chatAnnounceLabels = chatAnnounceLabels,
        )
        if (imSwitcherStripVisible(totalEntries = displayedGroups.size, inThread = gid != null, chipsLook = look.look.chips)) {
            GroupThreadSwitcherStrip(
                displayedGroups = displayedGroups,
                openGroupId = openGroupId,
                activeSessions = activeSessions,
                unreadGroups = unreadGroups,
                unreadGroupNotices = unreadGroupNotices,
                onSelectGroup = { g ->
                    chatNavigationState.openGroup(g.id, g.name)
                },
            )
        }

        if (gid == null) {
            if (allGroups.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    LinkpointStateBlock(
                        message = stringResource(R.string.chat_group_empty),
                        actionLabel = stringResource(R.string.shell_split_cockpit_pane_search),
                        onAction = { host.requestAppNavigation(tab = "SEARCH") },
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("group_empty_state"),
                    )
                }
                return
            }

            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.TopCenter,
            ) {
                GroupSearchAndSortControls(
                    query = groupSearchQuery,
                    onQueryChange = chatNavigationState::setGroupSearchQuery,
                    sortMode = groupSortMode,
                    onSortModeChange = chatNavigationState::setGroupSortMode,
                    worldInput = host.worldInput,
                    testTagPrefix = "group_chat",
                    modifier = Modifier
                        .widthIn(max = effectiveResponsiveMaxWidth(maxWidth = 760.dp, lookMeasure = look.measure))
                        .padding(
                            horizontal = LocalLinkpointDensity.current.screenPadding,
                            vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
                        ),
                )
            }

            if (displayedGroups.isEmpty()) {
                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    GroupEmptyFilterState(
                        query = groupSearchQuery,
                        onReset = { chatNavigationState.setGroupSearchQuery("") },
                        testTagPrefix = "group_chat",
                    )
                }
                return
            }

            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.TopCenter,
            ) {
                LazyColumn(
                    modifier = Modifier
                        .widthIn(max = effectiveResponsiveMaxWidth(maxWidth = 760.dp, lookMeasure = look.measure))
                        .fillMaxSize()
                        .testTag("group_conversations_list"),
                    contentPadding = look.densityTokens.screenContentPadding.withShellOverlayBottom(),
                    verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
                ) {
                    items(displayedGroups, key = { it.id }) { g ->
                        val messages = groupChat[g.id].orEmpty()
                        val last = messages.lastOrNull()
                        val isActive = g.id in activeSessions
                        val isSilenced = groupSilenceState.isSilenced(g.id, silenceClockMs)
                        val noticeCount = groupNotices.count { it.groupId == g.id }
                        val groupUnread = (unreadGroups[g.id] ?: 0) + (unreadGroupNotices[g.id] ?: 0)
                        val preview = when {
                            last != null -> formatRedactedChatPreview(
                                fromName = last.fromName,
                                fromId = last.fromId,
                                outgoing = last.outgoing,
                                text = last.text,
                                selfId = host.session.selfId,
                                hideNames = hideNames,
                                residentFallback = residentFallback,
                            )

                            isActive -> stringResource(R.string.chat_group_session_active_preview)

                            else -> stringResource(R.string.chat_group_tap_to_join_preview)
                        }
                        ThemedCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTagForGroupId("group_chat_item", g.id),
                            onClick = { chatNavigationState.openGroup(g.id, g.name) },
                            contentPadding = PaddingValues(),
                        ) {
                            SafeListItem(
                                containerColor = Color.Transparent,
                                leadingContent = {
                                    Icon(
                                        LinkpointIcons.Avatar.NearbyGroup,
                                        contentDescription = null,
                                        tint = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                },
                                headlineContent = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                                    ) {
                                        Text(
                                            text = g.name.ifBlank { "—" },
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false),
                                        )
                                        if (isSilenced) {
                                            Icon(
                                                imageVector = LinkpointIcons.Comms.NotificationsMuted,
                                                contentDescription = stringResource(R.string.group_chat_muted_cd),
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier
                                                    .size(16.dp)
                                                    .testTagForGroupId("group_chat_muted_icon", g.id),
                                            )
                                        }
                                        LinkpointBadge(count = groupUnread)
                                    }
                                },
                                supportingContent = {
                                    Text(preview, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                },
                                trailingContent = if (noticeCount > 0 || isActive) {
                                    {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                                        ) {
                                            if (noticeCount > 0) {
                                                ThemedSurface(
                                                    role = ThemedSurfaceRole.BADGE,
                                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                                ) {
                                                    Text(
                                                        text = pluralStringResource(R.plurals.chat_group_notice_count, noticeCount, noticeCount),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 2.dp),
                                                    )
                                                }
                                            }
                                            if (isActive) {
                                                ThemedSurface(
                                                    role = ThemedSurfaceRole.BADGE,
                                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                                ) {
                                                    Text(
                                                        text = stringResource(R.string.social_chat_live),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 2.dp),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                } else {
                                    null
                                },
                            )
                        }
                    }
                }
            }
            return
        }

        PredictiveBackContentHost(
            enabled = true,
            onBack = { chatNavigationState.clearActiveGroup() },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            val resolvedGroupName = groups.firstOrNull { it.id == gid }?.name?.takeIf { it.isNotBlank() }
                ?: openGroupName.ifBlank { "—" }
            val queueFullMsg = stringResource(R.string.chat_queue_full_error)
            val groupDraftKey = ChatDraftKey.Group(gid)
            var groupError by remember(gid) { mutableStateOf<String?>(null) }
            Column(Modifier.fillMaxSize()) {
                val lines = groupChat[gid].orEmpty()
                val groupAiThreadKey = app.linkpoint.viewer.chat.ChatIntelligenceController.groupThreadKey(gid.toString())
                GroupUnreadCaptureEffect(host, gid, resolvedGroupName, unreadGroups[gid] ?: 0, lines)
                LaunchedEffect(gid, isConnected) {
                    if (isConnected) {
                        val _ = runConnectedSessionAction(host.session) {
                            host.session.startGroupSession(gid)
                        }
                    }
                }
                val sessionNotices = remember(groupNotices, gid) { groupNotices.filter { it.groupId == gid } }
                val hasPendingNoticeAttachment = sessionNotices.any {
                    it.hasAttachment && it.attachmentState == NoticeAttachmentState.AVAILABLE
                }
                var showNotices by rememberSaveable(gid) { mutableStateOf(false) }
                var showRoster by rememberSaveable(gid) { mutableStateOf(false) }
                LaunchedEffect(hasPendingNoticeAttachment) {
                    if (hasPendingNoticeAttachment) showNotices = true
                }
                LaunchedEffect(gid, groupNoticeTarget, consumeHostTargets) {
                    if (consumeHostTargets && groupNoticeTarget == gid) {
                        showNotices = true
                        host.groupNoticeTarget.value = null
                    }
                }
                LaunchedEffect(gid, showNotices, sessionNotices.size) {
                    if (showNotices) {
                        host.session.markGroupNoticesRead(gid)
                    }
                }

                LaunchedEffect(isConnected) {
                    if (isConnected && groupError == disconnectedMsg) {
                        groupError = null
                    }
                }
                val groupScope = rememberCoroutineScope()
                val groupConversationId = ChatTranslationController.groupConversationId(gid.toString())
                val autoThreadIds by host.chatTranslationAutoThreadIds.collectAsStateWithLifecycle()
                val groupAutoTranslate = groupConversationId in autoThreadIds
                val targetLang by host.chatTranslationTargetLanguage.collectAsStateWithLifecycle()
                val translationStates by host.chatTranslationController.messageStates.collectAsStateWithLifecycle()
                val savedLandmarks by host.recentTeleportLocations.collectAsStateWithLifecycle()
                val mapBlocks by host.session.mapBlocks.collectAsStateWithLifecycle()
                val mapServerUrl by host.session.mapServerUrl.collectAsStateWithLifecycle()
                val detectedLanguages by host.chatTranslationController.conversationDetectedLanguages.collectAsStateWithLifecycle()
                val detectedSourceLang = detectedLanguages[groupConversationId]
                LaunchedEffect(groupAutoTranslate, lines, targetLang, groupConversationId) {
                    if (groupAutoTranslate) {
                        for (entry in lines.takeLast(30)) {
                            host.chatTranslationController.autoTranslateIncoming(
                                conversationId = groupConversationId,
                                messageId = entry.id,
                                rawText = entry.text,
                                isOutgoing = entry.outgoing,
                                isSystemMessage = false,
                            )
                        }
                    }
                }
                val groupCallController = rememberChatVoiceCallController(
                    host = host,
                    scopeKey = "group:$gid",
                    sessionId = gid,
                    label = resolvedGroupName,
                    isGroupCall = true,
                )

                var showGroupOverflowMenu by remember(gid) { mutableStateOf(false) }
                var showGroupMuteMenu by remember(gid) { mutableStateOf(false) }
                var showGroupNotificationRulesSheet by remember(gid) { mutableStateOf(false) }
                val activeSilenceRule = groupSilenceState.activeRuleFor(gid, silenceClockMs)
                val activeNotificationRule = groupRulesState.ruleFor(gid)
                val groupSearchState = rememberPersistedTranscriptSearchState(chatNavigationState, ChatConversationKey.Group(gid))
                val persistedGroupList = rememberPersistedChatListState(chatNavigationState, ChatConversationKey.Group(gid))
                val groupListState = persistedGroupList.listState
                val transcriptMessages = remember(lines, chatAnnounceLabels, residentFallback, hideNames, host.session.selfId) {
                    lines.map {
                        it.toTranscriptMessage(
                            labels = chatAnnounceLabels,
                            residentFallback = residentFallback,
                            hideNames = hideNames,
                            selfId = host.session.selfId,
                        )
                    }
                }
                val groupSearchMatches = rememberTranscriptSearchMatchesForMessages(
                    messages = transcriptMessages,
                    translationStates = translationStates,
                    mutedIds = mutedIds,
                    resolveContactSet = { senderId, isBlocked -> host.resolveContactSet(senderId, isBlocked) },
                    searchState = groupSearchState,
                    listState = groupListState,
                )
                val activeGroupSearchMatch = groupSearchMatches.getOrNull(groupSearchState.activeMatchIndex)

                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .transcriptSearchKeyShortcuts(
                            isOpen = groupSearchState.isOpen,
                            onOpen = { groupSearchState.open() },
                            onClose = { groupSearchState.close() },
                        )
                        .testTag("group_session_view"),
                ) {
                    val shellHeaderController = LocalShellSubscreenHeaderController.current
                    val inSplitCockpitPane = LocalInSplitCockpitPane.current
                    val hostHeaderInShell = shellHeaderController != null && !inSplitCockpitPane
                    val isGroupSessionActive = gid in activeSessions
                    val groupSessionStatus = if (isGroupSessionActive) {
                        stringResource(R.string.chat_group_session_active)
                    } else {
                        stringResource(R.string.chat_group_session_starting)
                    }
                    val groupBackCd = stringResource(R.string.chat_action_back_cd)
                    val groupMoreCd = stringResource(R.string.tab_more)
                    val groupRosterLabel = stringResource(R.string.social_chat_roster)
                    val groupVoiceCallLabel = stringResource(
                        R.string.social_voice_start_call_cd,
                        LocaleFormatters.isolateBidi(resolvedGroupName),
                    )
                    val groupRosterStateDesc = stringResource(
                        if (showRoster) R.string.a11y_state_expanded else R.string.a11y_state_collapsed,
                    )
                    val currentClearActiveGroup by rememberUpdatedState { chatNavigationState.clearActiveGroup() }
                    val currentGroupCallController by rememberUpdatedState(groupCallController)
                    val currentOnOpenFullLog by rememberUpdatedState(onOpenFullLog)
                    val groupAlwaysOverflowMenuItems: @Composable ColumnScope.(dismiss: () -> Unit) -> Unit = { dismiss ->
                        val muteMenuLabel = when (activeSilenceRule) {
                            null -> when (activeNotificationRule.deliveryMode) {
                                GroupNotificationDeliveryMode.ALL -> {
                                    val quietWindow = activeNotificationRule.quietHours
                                    if (quietWindow != null) {
                                        stringResource(
                                            R.string.group_notif_rules_status_quiet,
                                            formatQuietHoursRange(quietWindow, locale = groupsActiveLocale),
                                        )
                                    } else {
                                        stringResource(R.string.group_mute_chip_label)
                                    }
                                }

                                GroupNotificationDeliveryMode.MENTIONS_AND_KEYWORDS ->
                                    stringResource(R.string.group_notif_mode_mentions_title)

                                GroupNotificationDeliveryMode.BATCHED_DIGEST ->
                                    stringResource(R.string.group_notif_mode_digest_title)

                                GroupNotificationDeliveryMode.MUTED ->
                                    stringResource(R.string.group_mute_status_indefinite)
                            }

                            GroupSilenceRule.Indefinite -> stringResource(R.string.group_mute_status_indefinite)

                            GroupSilenceRule.UntilRelog -> stringResource(R.string.group_mute_status_until_relog)

                            is GroupSilenceRule.SnoozedUntil -> {
                                val mins = GroupChatSilenceState.remainingMinutes(
                                    activeSilenceRule.expiresAtMs,
                                    silenceClockMs,
                                )
                                pluralStringResource(R.plurals.group_mute_status_snoozed_short, mins, mins)
                            }
                        }
                        ThemedDropdownMenuItem(
                            text = { Text(muteMenuLabel) },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (activeSilenceRule != null) {
                                        LinkpointIcons.Comms.NotificationsMuted
                                    } else {
                                        LinkpointIcons.Comms.Notifications
                                    },
                                    contentDescription = null,
                                )
                            },
                            onClick = {
                                dismiss()
                                showGroupMuteMenu = true
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("group_overflow_mute_item"),
                        )
                        val groupAutoTranslateLabel = if (
                            groupAutoTranslate &&
                            !detectedSourceLang.isNullOrBlank() &&
                            detectedSourceLang != targetLang
                        ) {
                            stringResource(
                                R.string.social_chat_auto_translate_pair,
                                detectedSourceLang.uppercase(Locale.ROOT),
                                targetLang.uppercase(Locale.ROOT),
                            )
                        } else if (groupAutoTranslate) {
                            stringResource(
                                R.string.social_chat_auto_translate_target,
                                targetLang.uppercase(Locale.ROOT),
                            )
                        } else {
                            stringResource(R.string.social_chat_auto_translate_chip)
                        }
                        ThemedDropdownMenuItem(
                            text = { Text(groupAutoTranslateLabel) },
                            leadingIcon = {
                                Icon(LinkpointIcons.System.Locale, contentDescription = null)
                            },
                            trailingIcon = if (groupAutoTranslate) {
                                {
                                    Icon(
                                        imageVector = LinkpointIcons.Status.Confirm,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            } else {
                                null
                            },
                            selected = groupAutoTranslate,
                            onClick = {
                                dismiss()
                                host.toggleChatTranslationThreadAuto(groupConversationId)
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("group_auto_translate_chip"),
                        )
                        ThemedDropdownMenuItem(
                            text = {
                                Text(
                                    pluralStringResource(
                                        R.plurals.chat_group_notices_button,
                                        sessionNotices.size,
                                        sessionNotices.size,
                                    ),
                                )
                            },
                            leadingIcon = {
                                Icon(LinkpointIcons.Comms.GroupNotice, contentDescription = null)
                            },
                            trailingIcon = if (showNotices) {
                                {
                                    Icon(
                                        imageVector = LinkpointIcons.Status.Confirm,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            } else {
                                null
                            },
                            selected = showNotices,
                            onClick = {
                                dismiss()
                                showNotices = !showNotices
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("group_session_notices_toggle"),
                        )
                        val openLogsCallback = currentOnOpenFullLog
                        if (openLogsCallback != null) {
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(R.string.social_presence_and_logs_chat_im_logs)) },
                                leadingIcon = {
                                    Icon(LinkpointIcons.Nav.History, contentDescription = null)
                                },
                                onClick = {
                                    dismiss()
                                    openLogsCallback()
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("group_overflow_logs_item"),
                            )
                        }
                        ChatAiOptOutMenuItem(host, groupAiThreadKey, dismiss, "group_overflow_ai_optout_item")
                        if (isGroupSessionActive) {
                            ThemedDropdownMenuItem(
                                enabled = isConnected,
                                text = {
                                    Text(
                                        text = stringResource(R.string.social_chat_leave),
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = LinkpointIcons.System.Logout,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                    )
                                },
                                onClick = {
                                    dismiss()
                                    if (runConnectedSessionAction(
                                            session = host.session,
                                            disconnectedMessage = disconnectedMsg,
                                            onDisconnected = { groupError = it },
                                        ) {
                                            host.session.leaveGroupSession(gid)
                                        }
                                    ) {
                                        host.chatDrafts.clear(groupDraftKey)
                                        chatNavigationState.clearActiveGroup()
                                        chatNavigationState.clearTranscriptSearch(ChatConversationKey.Group(gid))
                                        chatNavigationState.clearScrollAnchor(ChatConversationKey.Group(gid))
                                    }
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("group_session_leave_button"),
                            )
                        }
                    }
                    DisposableEffect(
                        shellHeaderController,
                        hostHeaderInShell,
                        gid,
                        resolvedGroupName,
                        groupSessionStatus,
                        groupBackCd,
                        groupMoreCd,
                        groupRosterLabel,
                        groupVoiceCallLabel,
                        groupRosterStateDesc,
                        showRoster,
                        showNotices,
                        groupSearchState.isOpen,
                        groupCallController.isBusy,
                        activeSilenceRule,
                        activeNotificationRule,
                        silenceClockMs,
                        groupAutoTranslate,
                        detectedSourceLang,
                        targetLang,
                        sessionNotices.size,
                        isGroupSessionActive,
                        isConnected,
                        groupAiThreadKey,
                        groupConversationId,
                        disconnectedMsg,
                    ) {
                        if (hostHeaderInShell) {
                            shellHeaderController.set(
                                "chat_group",
                                ShellSubscreenHeader(
                                    title = resolvedGroupName,
                                    subtitle = groupSessionStatus,
                                    onBack = { currentClearActiveGroup() },
                                    backContentDescription = groupBackCd,
                                    backButtonTestTag = "group_header_back_button",
                                    extraActions = {
                                        TranscriptSearchHeaderButton(
                                            isOpen = groupSearchState.isOpen,
                                            onClick = { groupSearchState.toggle() },
                                            testTag = "group_search_button",
                                        )
                                        Box {
                                            ThemedIconButton(
                                                onClick = { showGroupOverflowMenu = true },
                                                modifier = Modifier
                                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                    .testTag("group_header_more_button"),
                                            ) {
                                                Icon(
                                                    imageVector = LinkpointIcons.Action.MoreVertical,
                                                    contentDescription = groupMoreCd,
                                                )
                                            }
                                            ThemedDropdownMenu(
                                                expanded = showGroupOverflowMenu,
                                                onDismissRequest = { showGroupOverflowMenu = false },
                                                modifier = Modifier.testTag("group_header_more_menu"),
                                            ) {
                                                ThemedDropdownMenuItem(
                                                    text = { Text(groupRosterLabel) },
                                                    leadingIcon = {
                                                        Icon(
                                                            imageVector = LinkpointIcons.Avatar.NearbyGroup,
                                                            contentDescription = null,
                                                        )
                                                    },
                                                    selected = showRoster,
                                                    onClick = {
                                                        showGroupOverflowMenu = false
                                                        showRoster = !showRoster
                                                    },
                                                    modifier = Modifier
                                                        .defaultMinSize(minHeight = 48.dp)
                                                        .semantics { stateDescription = groupRosterStateDesc }
                                                        .testTag("group_roster_toggle_button"),
                                                )
                                                ThemedDropdownMenuItem(
                                                    text = { Text(groupVoiceCallLabel) },
                                                    leadingIcon = {
                                                        Icon(
                                                            imageVector = LinkpointIcons.Comms.VoiceCall,
                                                            contentDescription = null,
                                                        )
                                                    },
                                                    enabled = !currentGroupCallController.isBusy,
                                                    onClick = {
                                                        showGroupOverflowMenu = false
                                                        currentGroupCallController.requestAndStart()
                                                    },
                                                    modifier = Modifier
                                                        .defaultMinSize(minHeight = 48.dp)
                                                        .testTag("group_voice_call_button"),
                                                )
                                                groupAlwaysOverflowMenuItems { showGroupOverflowMenu = false }
                                            }
                                            GroupMuteOptionsMenu(
                                                expanded = showGroupMuteMenu,
                                                onDismiss = { showGroupMuteMenu = false },
                                                hasActiveRule = activeSilenceRule != null,
                                                onUnmute = { host.unmuteGroup(gid) },
                                                onSilence = { duration -> host.silenceGroup(gid, duration) },
                                                onOpenNotificationRules = { showGroupNotificationRulesSheet = true },
                                            )
                                        }
                                    },
                                ),
                            )
                        } else {
                            shellHeaderController?.set("chat_group", null)
                        }
                        onDispose {
                            shellHeaderController?.set("chat_group", null)
                        }
                    }
                    val groupSecondaryHeaderActions = listOf(
                        AdaptiveActionItem(
                            label = groupRosterLabel,
                            icon = LinkpointIcons.Avatar.NearbyGroup,
                            selected = showRoster,
                            stateDescription = groupRosterStateDesc,
                            onClick = { showRoster = !showRoster },
                            testTag = "group_roster_toggle_button",
                            inlineContent = {
                                GroupHeaderRosterToggle(
                                    groupId = gid,
                                    rostersFlow = host.session.groupSessionRosters,
                                    isOpen = showRoster,
                                    onToggle = { showRoster = !showRoster },
                                )
                            },
                        ),
                        AdaptiveActionItem(
                            label = groupVoiceCallLabel,
                            icon = LinkpointIcons.Comms.VoiceCall,
                            enabled = !groupCallController.isBusy,
                            onClick = groupCallController.requestAndStart,
                            testTag = "group_voice_call_button",
                            inlineContent = {
                                ChatVoiceCallIconButton(
                                    controller = groupCallController,
                                    label = resolvedGroupName,
                                    testTag = "group_voice_call_button",
                                )
                            },
                        ),
                    )
                    if (!hostHeaderInShell) {
                        ResponsiveReadingChromeContainer {
                            AdaptiveHeaderActionBar(
                                modifier = Modifier.testTag("group_thread_header"),
                                contentPadding = PaddingValues(end = LocalLinkpointDensity.current.textButtonHorizontalPadding),
                                horizontalSpacing = 4.dp,
                                applyHeaderChrome = true,
                                leadingAction = {
                                    ThemedIconButton(
                                        onClick = { chatNavigationState.clearActiveGroup() },
                                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                                    ) {
                                        Icon(LinkpointIcons.Nav.Back, groupBackCd)
                                    }
                                },
                                title = {
                                    val cs = MaterialTheme.colorScheme
                                    val groupHeaderStyle = LookResolver.resolveScreenHeaderStyle(
                                        layout = LocalLinkpointLayout.current,
                                        colorScheme = cs,
                                        typography = MaterialTheme.typography,
                                        accentColor = cs.primary,
                                        extra = LocalLinkpoint.current,
                                        highContrast = LocalLinkpointLook.current.highContrast,
                                    )
                                    val formattedGroupName = groupHeaderStyle.formatTitle(resolvedGroupName)
                                    Column {
                                        Text(
                                            text = formattedGroupName,
                                            style = groupHeaderStyle.titleStyle,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.linkpointHeaderTitleSemantics(
                                                rawTitle = resolvedGroupName,
                                                formattedTitle = formattedGroupName,
                                            ),
                                        )
                                        Text(
                                            text = groupSessionStatus,
                                            style = groupHeaderStyle.subtitleStyle,
                                            color = groupHeaderStyle.subtitleColor,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.linkpointPoliteStatus(),
                                        )
                                    }
                                },
                                primaryAction = AdaptiveActionItem(
                                    label = stringResource(R.string.chat_inline_search_open_cd),
                                    onClick = { groupSearchState.toggle() },
                                    testTag = "group_search_button",
                                    inlineContent = {
                                        TranscriptSearchHeaderButton(
                                            isOpen = groupSearchState.isOpen,
                                            onClick = { groupSearchState.toggle() },
                                            testTag = "group_search_button",
                                        )
                                    },
                                ),
                                secondaryActions = groupSecondaryHeaderActions,
                                overflowExpanded = showGroupOverflowMenu,
                                onOverflowExpandedChange = { showGroupOverflowMenu = it },
                                overflowButtonTestTag = "group_header_more_button",
                                overflowMenuTestTag = "group_header_more_menu",
                                alwaysOverflowActions = groupAlwaysOverflowMenuItems,
                                trailingPinnedAction = {
                                    Box {
                                        GroupMuteOptionsMenu(
                                            expanded = showGroupMuteMenu,
                                            onDismiss = { showGroupMuteMenu = false },
                                            hasActiveRule = activeSilenceRule != null,
                                            onUnmute = { host.unmuteGroup(gid) },
                                            onSilence = { duration -> host.silenceGroup(gid, duration) },
                                            onOpenNotificationRules = { showGroupNotificationRulesSheet = true },
                                        )
                                    }
                                },
                            )
                        }
                    }
                    if (showGroupNotificationRulesSheet) {
                        GroupNotificationRulesSheet(
                            groupName = resolvedGroupName,
                            initialRule = activeNotificationRule,
                            activeSilenceRule = activeSilenceRule,
                            onSaveRule = { rule -> host.updateGroupNotificationRule(gid, rule) },
                            onQuickSnooze = { duration -> host.silenceGroup(gid, duration) },
                            onUnmute = { host.unmuteGroup(gid) },
                            onDismiss = { showGroupNotificationRulesSheet = false },
                        )
                    }
                    ChatVoiceCallFeedbackBanner(
                        controller = groupCallController,
                        canRetry = isConnected,
                        testTag = "group_voice_call_feedback_banner",
                    )
                    if (!hostHeaderInShell) {
                        ThemedHorizontalDivider()
                    }
                    ChatThreadDigestHeader(host = host, threadKey = groupAiThreadKey)
                    InlineTranscriptSearchBar(
                        visible = groupSearchState.isOpen,
                        query = groupSearchState.query,
                        onQueryChange = groupSearchState::updateQuery,
                        activeMatchIndex = groupSearchState.activeMatchIndex,
                        totalMatches = groupSearchMatches.size,
                        onPrevious = { groupSearchState.previousMatch(groupSearchMatches.size) },
                        onNext = { groupSearchState.nextMatch(groupSearchMatches.size) },
                        onClose = { groupSearchState.close() },
                        worldInput = host.worldInput,
                        testTagPrefix = "group",
                        showSearchOlderLogs = chatLogsEnabled && onSearchOlderLogs != null,
                        onSearchOlderLogs = onSearchOlderLogs?.let { handoff ->
                            { handoff("group_$gid", groupSearchState.query) }
                        },
                    )

                    if (showNotices) {
                        ThemedSurface(
                            role = ThemedSurfaceRole.PANEL,
                            shape = RectangleShape,
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            useDefaultBorder = false,
                            modifier = Modifier
                                .fillMaxWidth()
                                .adaptiveViewportMaxHeight(
                                    viewportFraction = 0.38f,
                                    fallbackMaxHeight = 260.dp,
                                )
                                .testTag("group_session_notice_list"),
                        ) {
                            if (sessionNotices.isEmpty()) {
                                ResponsiveReadingChromeContainer {
                                    Text(
                                        text = stringResource(R.string.social_chat_no_notices_received_in_during, LocaleFormatters.isolateBidi(resolvedGroupName)),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(LocalLinkpointDensity.current.menuItemHorizontalPadding),
                                    )
                                }
                            } else {
                                ResponsiveLazyColumn(
                                    contentPadding = PaddingValues(LocalLinkpointDensity.current.listSpacing),
                                ) {
                                    items(sessionNotices, key = { it.id }) { notice ->
                                        GroupNoticeCard(notice = notice, host = host, exportScope = groupScope, showGroupName = false)
                                    }
                                }
                            }
                        }
                        ThemedHorizontalDivider()
                    }

                    val queuedMessages by host.outboundChatQueue.pendingMessages.collectAsStateWithLifecycle()
                    val groupQueued = remember(queuedMessages, gid) {
                        queuedMessages.filter { (it.target as? OutboundChatTarget.GroupChat)?.groupId == gid }
                    }
                    val keywordAlertConfig by host.keywordAlertConfig.collectAsStateWithLifecycle()
                    val keywordMatcher = remember(keywordAlertConfig, host.session.selfName) {
                        KeywordAlertMatcher.compile(keywordAlertConfig, host.session.selfName)
                    }
                    val keywordAlertStyle = resolveKeywordAlertStyle(keywordAlertConfig.highlightStyle)
                    val windowLayoutClass = LocalWindowLayoutClass.current
                    val splitSelection = LocalNonWorldSplitSelection.current
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                        val isWide = windowLayoutClass.canUseInternalTwoPaneSplit(
                            containerWidthDp = maxWidth,
                            splitSelection = splitSelection,
                            inSplitCockpitPane = inSplitCockpitPane,
                        )
                        val groupChatDisplay = rememberChatDisplayPrefs(host)
                        val groupFriendIds = rememberFriendIds(host)
                        val transcriptPane: @Composable (Modifier) -> Unit = { mod ->
                            TranscriptList(
                                messages = transcriptMessages,
                                emptyMessage = stringResource(R.string.social_chat_group_session_joined_empty),
                                clipboardLabel = stringResource(R.string.chat_clipboard_label_group_message),
                                rowTestTagPrefix = "group_message_row_",
                                modifier = mod,
                                chatFontSize = groupChatDisplay.chatFontSize,
                                showChatTimestamps = groupChatDisplay.showChatTimestamps,
                                showChatTimestampSeconds = groupChatDisplay.showChatTimestampSeconds,
                                clockDisplayMode = groupChatDisplay.clockDisplayMode,
                                chatTextColors = groupChatDisplay.chatTextColors,
                                friendIds = groupFriendIds,
                                conversationKey = gid,
                                listState = groupListState,
                                initialAtBottom = persistedGroupList.initialAtBottom,
                                searchQuery = if (groupSearchState.isOpen) groupSearchState.query else "",
                                activeSearchMatch = activeGroupSearchMatch,
                                searchPausedAutoScroll = groupSearchState.isOpen,
                                selfId = host.session.selfId,
                                mutedIds = mutedIds,
                                queuedMessages = groupQueued,
                                onCancelQueued = { val _ = host.cancelQueuedChatMessage(it) },
                                keywordMatcher = keywordMatcher,
                                keywordScope = KeywordAlertScope.GROUP_CHAT,
                                keywordHighlightColor = keywordAlertStyle.spanForeground,
                                keywordAlertStyle = keywordAlertStyle,
                                onOpenProfile = { senderId, senderName -> host.openProfile(senderId, senderName) },
                                onSendIm = onSendIm,
                                onClipToEvidenceLocker = { target ->
                                    val _ = host.clipChatMessageToEvidenceLocker(
                                        messageId = target.messageId,
                                        senderId = target.senderId,
                                        senderName = target.senderName,
                                        bodyText = target.bodyText,
                                        timestampMs = target.timestampMs,
                                        isObject = target.isObject,
                                        channelLabel = target.channelLabel ?: "Group",
                                    )
                                },
                                onToggleBlock = { senderId, senderName, _, currentlyMuted ->
                                    val _ = runConnectedSessionAction(
                                        session = host.session,
                                        disconnectedMessage = disconnectedMsg,
                                        onDisconnected = { groupError = it },
                                    ) {
                                        if (currentlyMuted) {
                                            host.session.unmuteEntity(senderId, senderName)
                                        } else {
                                            host.session.muteEntity(senderId, senderName, isObject = false)
                                        }
                                    }
                                },
                                onTeleportLandmark = { dest ->
                                    host.teleportToLocation(dest.region, dest.x.toFloat(), dest.y.toFloat(), dest.z.toFloat())
                                },
                                onViewLandmarkOnMap = host::openLocationOnMap,
                                onSaveLandmark = host::saveLandmarkDestination,
                                isConnected = isConnected,
                                savedLandmarks = savedLandmarks,
                                mapBlocks = mapBlocks,
                                mapServerUrl = mapServerUrl,
                                mapTileLoader = host.mapTileLoader,
                                onLinkClick = { uri, sender -> host.handleViewerUri(uri, sourceLabel = sender) },
                                resolveAgentName = { if (hideNames && it != host.session.selfId) null else host.session.knownName(it) },
                                resolveContactSet = { id, isBlocked -> host.resolveContactSet(id, isBlocked) },
                                resolveGroupName = { id -> host.session.groups.value.firstOrNull { it.id == id }?.name },
                                onOpenFullLog = onOpenFullLog,
                                translationStates = translationStates,
                                onTranslateMessage = { msgId, body ->
                                    host.chatTranslationController.translateMessage(
                                        messageId = msgId,
                                        rawText = body,
                                        conversationId = groupConversationId,
                                    )
                                },
                                onToggleOriginal = { msgId -> host.chatTranslationController.toggleShowOriginal(msgId) },
                            )
                        }

                        val rosterPaneWidth = computeAdaptiveSidePaneWidth(
                            containerWidth = maxWidth,
                            fraction = GROUP_ROSTER_PANE_WIDTH_FRACTION,
                            minWidth = GROUP_ROSTER_PANE_MIN_WIDTH,
                            maxWidth = GROUP_ROSTER_PANE_MAX_WIDTH,
                            minPrimaryWidth = GROUP_TRANSCRIPT_MIN_PRIMARY_WIDTH,
                        )
                        val density = LocalLinkpointDensity.current
                        MovableListDetailContainer(
                            useTwoPane = isWide,
                            showDetail = showRoster,
                            onDismissDetail = { showRoster = false },
                            detailSheetTitle = stringResource(R.string.social_chat_group_roster),
                            layoutKey = isWide,
                            primaryTwoPaneModifier = { Modifier.weight(1f).fillMaxHeight().testTag("group_transcript_pane") },
                            detailTwoPaneModifier = {
                                Modifier
                                    .width(rosterPaneWidth)
                                    .fillMaxHeight()
                                    .testTag("group_roster_pane")
                                    .padding(density.menuItemVerticalPadding)
                            },
                            detailSheetContentModifier = Modifier.padding(
                                horizontal = density.screenPadding,
                                vertical = density.menuItemVerticalPadding,
                            ),
                            primaryContent = transcriptPane,
                            detailContent = { detailMod ->
                                LiveGroupRosterPanel(
                                    host = host,
                                    groupId = gid,
                                    groupName = resolvedGroupName,
                                    lines = lines,
                                    mutedIds = mutedIds,
                                    onClose = { showRoster = false },
                                    onOpenProfile = { pid, pname ->
                                        if (!isWide) showRoster = false
                                        host.openProfile(pid, pname)
                                    },
                                    onToggleBlock = { pid, pname, isBlocked ->
                                        val _ = runConnectedSessionAction(
                                            session = host.session,
                                            disconnectedMessage = disconnectedMsg,
                                            onDisconnected = { groupError = it },
                                        ) {
                                            if (isBlocked) {
                                                host.session.unmuteEntity(pid, pname)
                                            } else {
                                                host.session.muteEntity(pid, pname, isObject = false)
                                            }
                                        }
                                    },
                                    modifier = detailMod,
                                )
                            },
                        )
                    }

                    GroupChatComposerSection(
                        host = host,
                        gid = gid,
                        resolvedGroupName = resolvedGroupName,
                        lines = lines,
                        groupDraftKey = groupDraftKey,
                        isConnected = isConnected,
                        detectedSourceLang = detectedSourceLang,
                        targetLang = targetLang,
                        disconnectedMsg = disconnectedMsg,
                        queueFullMsg = queueFullMsg,
                        groupError = groupError,
                        onGroupErrorChange = { groupError = it },
                    )
                }
            }
        }
    }
}

@Composable
private fun GroupChatComposerSection(
    host: ViewerHost,
    gid: UUID,
    resolvedGroupName: String,
    lines: List<GroupChatEntry>,
    groupDraftKey: ChatDraftKey.Group,
    isConnected: Boolean,
    detectedSourceLang: String?,
    targetLang: String,
    disconnectedMsg: String,
    queueFullMsg: String,
    groupError: String?,
    onGroupErrorChange: (String?) -> Unit,
) {
    val text by remember(host, groupDraftKey) {
        host.chatDrafts.draftFlow(groupDraftKey)
    }.collectAsStateWithLifecycle()
    var replyTranslateEnabled by rememberSaveable(gid) { mutableStateOf(false) }
    var replyLanguageCode by rememberSaveable(gid) {
        mutableStateOf(detectedSourceLang ?: if (targetLang == "es") "en" else "es")
    }
    var showReplyLanguagePicker by rememberSaveable(gid) { mutableStateOf(false) }
    LaunchedEffect(detectedSourceLang) {
        if (!replyTranslateEnabled && !detectedSourceLang.isNullOrBlank() && detectedSourceLang != targetLang) {
            replyLanguageCode = detectedSourceLang
        }
    }
    val outgoingPreview = rememberOutgoingTranslationPreview(
        host = host,
        enabled = replyTranslateEnabled,
        draftText = text,
        replyLanguageCode = replyLanguageCode,
        isLocalChat = false,
    )
    if (showReplyLanguagePicker) {
        TranslationTargetLanguageSheet(
            selectedCode = replyLanguageCode,
            onSelect = { code ->
                replyLanguageCode = code
                showReplyLanguagePicker = false
            },
            onDismiss = { showReplyLanguagePicker = false },
        )
    }

    val rlvaImRestrictedMsg = stringResource(R.string.core_notice_rlva_im_restricted)
    Composer(
        host = host,
        text = text,
        onText = {
            host.chatDrafts.setDraft(groupDraftKey, it)
            if (groupError != null) onGroupErrorChange(null)
        },
        hint = stringResource(R.string.chat_message_hint, LocaleFormatters.isolateBidi(resolvedGroupName)),
        errorMessage = groupError,
        dictationKey = groupDraftKey,
        canAutoSend = isConnected || host.canQueueOutboundChat(),
        onDictationError = onGroupErrorChange,
        replyTranslateEnabled = replyTranslateEnabled,
        onToggleReplyTranslate = { replyTranslateEnabled = !replyTranslateEnabled },
        smartReplyBanner = {
            GroupSmartReplyBanner(host, gid, resolvedGroupName, lines, groupDraftKey, disconnectedMsg, onGroupErrorChange)
        },
        previewBanner = if (replyTranslateEnabled) {
            {
                OutgoingTranslationPreviewStrip(
                    replyLanguageCode = replyLanguageCode,
                    previewState = outgoingPreview,
                    onPickLanguage = { showReplyLanguagePicker = true },
                    onClose = { replyTranslateEnabled = false },
                )
            }
        } else {
            null
        },
    ) { outgoingText ->
        val payload = resolveTranslatedOutgoingPayload(outgoingText, text, replyTranslateEnabled, outgoingPreview)
        val _ = dispatchGroupChatWithRlvaGuard(
            host = host,
            groupId = gid,
            groupName = resolvedGroupName,
            outgoingText = outgoingText,
            payload = payload,
            draftKey = groupDraftKey,
            disconnectedMsg = disconnectedMsg,
            queueFullMsg = queueFullMsg,
            rlvaImRestrictedMsg = rlvaImRestrictedMsg,
            onError = onGroupErrorChange,
        )
    }
}
