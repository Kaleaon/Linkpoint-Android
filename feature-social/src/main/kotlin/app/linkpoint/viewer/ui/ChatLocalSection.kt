package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.OutboundChatTarget
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.tools.ContactSets
import app.linkpoint.viewer.ChatConversationKey
import app.linkpoint.viewer.ChatDraftKey
import app.linkpoint.viewer.KeywordAlertMatcher
import app.linkpoint.viewer.KeywordAlertScope
import app.linkpoint.viewer.RlvaNearbyFilter
import app.linkpoint.viewer.RlvaPrivacyRedactor
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.chat.ChatTranslationController
import app.linkpoint.viewer.clipChatMessageToEvidenceLocker
import app.linkpoint.viewer.data.ChatLogStore
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.AdaptiveActionItem
import app.linkpoint.viewer.ui.components.InlineTranscriptSearchBar
import app.linkpoint.viewer.ui.components.ResponsiveReadingChromeContainer
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.TranscriptSearchState
import app.linkpoint.viewer.ui.components.chatAnnouncementLabels
import app.linkpoint.viewer.ui.components.computeTranscriptSearchMatches
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.transcriptSearchKeyShortcuts
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.feature.social.R as SocialR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun LocalChat(
    host: ViewerHost,
    lines: List<ChatEntry>,
    isConnected: Boolean,
    searchState: TranscriptSearchState,
    onOpenFullLog: () -> Unit,
    onSearchOlderLogs: (query: String) -> Unit,
    compactHeaderContent: (@Composable () -> Unit)? = null,
) {
    val mutedIds by host.session.mutedIds.collectAsStateWithLifecycle()
    val savedLandmarks by host.recentTeleportLocations.collectAsStateWithLifecycle()
    val mapBlocks by host.session.mapBlocks.collectAsStateWithLifecycle()
    val mapServerUrl by host.session.mapServerUrl.collectAsStateWithLifecycle()
    val chatLogsEnabled by host.chatLogsEnabled.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
    val localTypingPeers by host.session.localTypingPeers.collectAsStateWithLifecycle()
    val nearby by host.session.nearby.collectAsStateWithLifecycle()
    val privacyPolicy = remember(rlvaEnabled, rlvaRestrictions) {
        RlvaPrivacyRedactor.resolve(rlvaEnabled = rlvaEnabled, rlva = host.session.rlva)
    }
    val hideNearbyNames = privacyPolicy.hideNames
    val canShowNearby = remember(rlvaEnabled, rlvaRestrictions) {
        RlvaNearbyFilter.canShowNearby(rlvaEnabled = rlvaEnabled, rlva = host.session.rlva)
    }
    val rlvaAllowsCameraLookup = !hideNearbyNames && !privacyShield.isActive && canShowNearby
    val nearbyResidentIds = remember(nearby) {
        nearby.mapTo(HashSet(nearby.size)) { it.id }
    }
    val canShowLocalName: (UUID?) -> Boolean = remember(privacyPolicy, privacyShield.isActive) {
        { avatarId -> !privacyShield.isActive && privacyPolicy.canShowNameFor(avatarId) }
    }
    val hiddenSenderFallback = stringResource(UiComponentsR.string.social_people_radar_legend_resident)
    val chatAnnounceLabels = chatAnnouncementLabels()
    val chatBarCommandLineEnabled by host.chatBarCommandLineEnabled.collectAsStateWithLifecycle()
    val contactSetState by host.contactSetState.collectAsStateWithLifecycle()
    val localAuto by host.chatTranslationLocalAuto.collectAsStateWithLifecycle()
    val targetLang by host.chatTranslationTargetLanguage.collectAsStateWithLifecycle()
    val translationStates by host.chatTranslationController.messageStates.collectAsStateWithLifecycle()
    val detectedLanguages by host.chatTranslationController.conversationDetectedLanguages.collectAsStateWithLifecycle()
    val queuedMessages by host.outboundChatQueue.pendingMessages.collectAsStateWithLifecycle()
    val localQueued = remember(queuedMessages) {
        queuedMessages.filter { it.target is OutboundChatTarget.LocalChat }
    }
    val keywordAlertConfig by host.keywordAlertConfig.collectAsStateWithLifecycle()
    val keywordMatcher = remember(keywordAlertConfig, host.session.selfName) {
        KeywordAlertMatcher.compile(keywordAlertConfig, host.session.selfName)
    }
    val keywordAlertStyle = resolveKeywordAlertStyle(keywordAlertConfig.highlightStyle)
    val disconnectedMsg = stringResource(UiComponentsR.string.shell_reconnecting_action_unavailable)
    val queueFullMsg = stringResource(FeatureSocialR.string.chat_queue_full_error)
    var slashStatusAnnouncement by remember { mutableStateOf("") }
    var slashErrorAnnouncement by remember { mutableStateOf("") }
    var commandError by remember { mutableStateOf<String?>(null) }
    var lookAtNotice by remember { mutableStateOf<String?>(null) }
    var lookAtNoticeIsError by remember { mutableStateOf(false) }
    val localContext = LocalContext.current
    val handleLookAtResult: (LookAtLastChatterResult) -> Unit = { result ->
        when (result) {
            is LookAtLastChatterResult.RlvaRestricted -> {
                slashErrorAnnouncement = result.message
                slashStatusAnnouncement = ""
                lookAtNotice = result.message
                lookAtNoticeIsError = true
            }

            is LookAtLastChatterResult.Focused,
            is LookAtLastChatterResult.NoRecentChatter,
            is LookAtLastChatterResult.SpeakerNotNearby,
            -> {
                slashErrorAnnouncement = ""
                slashStatusAnnouncement = result.message
                lookAtNotice = result.message
                lookAtNoticeIsError = false
            }
        }
    }
    val defaultReplyLanguageCode = detectedLanguages[ChatTranslationController.LOCAL_CONVERSATION_ID]
        ?: if (targetLang == "es") "en" else "es"
    LaunchedEffect(localAuto, lines, targetLang) {
        if (localAuto) {
            for (entry in lines.takeLast(30)) {
                host.chatTranslationController.autoTranslateIncoming(
                    conversationId = ChatTranslationController.LOCAL_CONVERSATION_ID,
                    messageId = entry.id,
                    rawText = AccessibleControlsDefaults.formatChatBodyText(entry),
                    isOutgoing = entry.outgoing,
                    isSystemMessage = entry.kind == ChatKind.SYSTEM,
                )
            }
        }
    }
    LaunchedEffect(isConnected) {
        if (isConnected && commandError == disconnectedMsg) {
            commandError = null
        }
    }
    val persistedList = rememberPersistedChatListState(host.chatNavigationState, ChatConversationKey.Local)
    val listState = persistedList.listState
    val localResidentFallback = stringResource(UiComponentsR.string.notif_fallback_resident)
    val localChatDisplay = rememberChatDisplayPrefs(host)
    val localFriendIds = rememberFriendIds(host)
    val imChannelLabel = stringResource(FeatureSocialR.string.social_recent_source_im)
    val groupFallbackLabel = stringResource(FeatureSocialR.string.notif_fallback_group)
    val conferenceFallbackLabel = stringResource(FeatureSocialR.string.notif_fallback_conference)
    val hideMirroredNames = hideNearbyNames || privacyShield.isActive
    val mirroredImEntries = if (localChatDisplay.showImsInLocalChat) {
        val initialIms = remember(host.session.chat) { filterLiveMirroredImEntries(host.session.chat.value) }
        val imFlow = remember(host.session.chat) {
            host.session.chat.map(::filterLiveMirroredImEntries).distinctUntilChanged()
        }
        imFlow.collectAsStateWithLifecycle(initialValue = initialIms).value
    } else {
        emptyList()
    }
    val mirroredConferenceChat = if (localChatDisplay.showImsInLocalChat) {
        host.session.conferenceChat.collectAsStateWithLifecycle().value
    } else {
        emptyMap()
    }
    val mirroredConferenceSessions = if (localChatDisplay.showImsInLocalChat) {
        host.session.conferenceSessions.collectAsStateWithLifecycle().value
    } else {
        emptyMap()
    }
    val mirroredGroupChat = if (localChatDisplay.showGroupChatInLocalChat) {
        host.session.groupChat.collectAsStateWithLifecycle().value
    } else {
        emptyMap()
    }
    val mirroredGroups = if (localChatDisplay.showGroupChatInLocalChat) {
        host.session.groups.collectAsStateWithLifecycle().value
    } else {
        emptyList()
    }
    val conferenceTitles = remember(mirroredConferenceSessions) {
        mirroredConferenceSessions.mapValues { (_, session) -> session.title }
    }
    val groupNames = remember(mirroredGroups) {
        mirroredGroups.associate { it.id to it.name }
    }
    val chatNavState by host.chatNavigationState.state.collectAsStateWithLifecycle()
    val sourceFilter = chatNavState.localChatSourceFilter
    val allTranscriptMessages = remember(
        lines,
        localChatDisplay.showImsInLocalChat,
        localChatDisplay.showGroupChatInLocalChat,
        mirroredImEntries,
        mirroredConferenceChat,
        conferenceTitles,
        mirroredGroupChat,
        groupNames,
        mutedIds,
        hideNearbyNames,
        hideMirroredNames,
        canShowLocalName,
        hiddenSenderFallback,
        chatAnnounceLabels,
        imChannelLabel,
        groupFallbackLabel,
        conferenceFallbackLabel,
    ) {
        mergeLocalAndMirroredMessages(
            localLines = lines,
            showImsInLocalChat = localChatDisplay.showImsInLocalChat,
            showGroupChatInLocalChat = localChatDisplay.showGroupChatInLocalChat,
            imLines = mirroredImEntries,
            conferenceChat = mirroredConferenceChat,
            conferenceTitles = conferenceTitles,
            groupChat = mirroredGroupChat,
            groupNames = groupNames,
            mutedIds = mutedIds,
            hideLocalNames = hideNearbyNames || privacyShield.isActive,
            hideMirroredNames = hideMirroredNames,
            selfId = host.session.selfId,
            residentFallback = hiddenSenderFallback,
            labels = chatAnnounceLabels,
            imChannelLabel = imChannelLabel,
            groupFallbackLabel = groupFallbackLabel,
            conferenceFallbackLabel = conferenceFallbackLabel,
            canShowLocalName = canShowLocalName,
            canShowMirroredName = canShowLocalName,
        )
    }
    val transcriptMessages = remember(allTranscriptMessages, sourceFilter) {
        filterTranscriptMessagesBySource(allTranscriptMessages, sourceFilter)
    }
    val hiddenTranscriptMessages = remember(allTranscriptMessages, sourceFilter) {
        if (sourceFilter == LocalChatSourceFilter.ALL) {
            emptyList()
        } else {
            allTranscriptMessages.filterNot { sourceFilter.matchesTranscriptMessage(it) }
        }
    }
    val hiddenCount = hiddenTranscriptMessages.size
    val resolveContactSet: (UUID, Boolean) -> app.linkpoint.core.tools.ResolvedContactSetInfo = remember(contactSetState) {
        { id, isBlocked -> ContactSets.resolve(contactSetState, id, isBlocked) }
    }
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .transcriptSearchKeyShortcuts(
                isOpen = searchState.isOpen,
                onOpen = { searchState.open() },
                onClose = { searchState.close() },
            ),
    ) {
        val effectiveFontScale = currentEffectiveFontScale()
        val foldLookAtIntoTranscript = compactHeaderContent != null ||
            shouldFoldSearchFilterHeaderIntoList(availableHeight = maxHeight, effectiveFontScale = effectiveFontScale)
        val searchMatches = rememberTranscriptSearchMatchesForMessages(
            messages = transcriptMessages,
            translationStates = translationStates,
            mutedIds = mutedIds,
            resolveContactSet = resolveContactSet,
            searchState = searchState,
            listState = listState,
            leadingLayoutItems = if (compactHeaderContent != null || foldLookAtIntoTranscript) 1 else 0,
        )
        val hiddenSearchMatchCount = remember(
            hiddenTranscriptMessages,
            translationStates,
            mutedIds,
            resolveContactSet,
            searchState.isOpen,
            searchState.query,
            searchMatches.size,
        ) {
            if (!searchState.isOpen || searchState.query.trim().isEmpty() || searchMatches.isNotEmpty() || hiddenTranscriptMessages.isEmpty()) {
                0
            } else {
                val hiddenSearchableItems = buildSearchableTranscriptItems(
                    messages = hiddenTranscriptMessages,
                    translationStates = translationStates,
                    mutedIds = mutedIds,
                    resolveContactSet = resolveContactSet,
                )
                computeTranscriptSearchMatches(hiddenSearchableItems, searchState.query).size
            }
        }
        val lookAtActionRow: @Composable () -> Unit = {
            LocalChatLookAtActionRow(
                sourceFilter = sourceFilter,
                onSelectSourceFilter = host.chatNavigationState::setLocalChatSourceFilter,
                hiddenCount = hiddenCount,
                hiddenSearchMatchCount = hiddenSearchMatchCount,
                onShowAllSources = { host.chatNavigationState.setLocalChatSourceFilter(LocalChatSourceFilter.ALL) },
                enabled = !privacyShield.isActive,
                notice = lookAtNotice,
                noticeIsError = lookAtNoticeIsError,
                onLookAtLastChatter = {
                    handleLookAtResult(
                        focusCameraOnLastLocalChatter(
                            host = host,
                            context = localContext,
                        ),
                    )
                },
            )
        }
        val effectiveHeaderContent: (@Composable () -> Unit)? = if (compactHeaderContent != null || foldLookAtIntoTranscript) {
            {
                Column(modifier = Modifier.fillMaxWidth()) {
                    compactHeaderContent?.invoke()
                    if (foldLookAtIntoTranscript) {
                        lookAtActionRow()
                    }
                }
            }
        } else {
            null
        }
        val activeSearchMatch = searchMatches.getOrNull(searchState.activeMatchIndex)
        Column(Modifier.fillMaxSize()) {
            if (slashStatusAnnouncement.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .size(1.dp)
                        .linkpointPoliteStatus(slashStatusAnnouncement)
                        .testTag("local_chat_slash_status"),
                )
            }
            if (slashErrorAnnouncement.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .size(1.dp)
                        .linkpointAssertiveAlert(slashErrorAnnouncement)
                        .testTag("local_chat_slash_error"),
                )
            }
            InlineTranscriptSearchBar(
                visible = searchState.isOpen,
                query = searchState.query,
                onQueryChange = searchState::updateQuery,
                activeMatchIndex = searchState.activeMatchIndex,
                totalMatches = searchMatches.size,
                onPrevious = { searchState.previousMatch(searchMatches.size) },
                onNext = { searchState.nextMatch(searchMatches.size) },
                onClose = { searchState.close() },
                worldInput = host.worldInput,
                testTagPrefix = "local_chat",
                showSearchOlderLogs = chatLogsEnabled,
                onSearchOlderLogs = { onSearchOlderLogs(searchState.query) },
            )
            if (!foldLookAtIntoTranscript) {
                lookAtActionRow()
            }
            TranscriptList(
                messages = transcriptMessages,
                emptyMessage = if (sourceFilter != LocalChatSourceFilter.ALL && allTranscriptMessages.isNotEmpty()) {
                    stringResource(SocialR.string.social_chat_source_filter_empty)
                } else {
                    stringResource(FeatureSocialR.string.social_chat_transcript_empty)
                },
                clipboardLabel = stringResource(FeatureSocialR.string.chat_link_clipboard_message_label),
                rowTestTagPrefix = "chat_message_row_",
                modifier = Modifier.weight(1f),
                chatFontSize = localChatDisplay.chatFontSize,
                showChatTimestamps = localChatDisplay.showChatTimestamps,
                showChatTimestampSeconds = localChatDisplay.showChatTimestampSeconds,
                clockDisplayMode = localChatDisplay.clockDisplayMode,
                chatTextColors = localChatDisplay.chatTextColors,
                friendIds = localFriendIds,
                onQuickReplyMirrored = { replyTarget ->
                    openMirroredReplyTarget(
                        host = host,
                        target = replyTarget,
                        residentFallback = localResidentFallback,
                    )
                },
                listState = listState,
                initialAtBottom = persistedList.initialAtBottom,
                searchQuery = if (searchState.isOpen) searchState.query else "",
                activeSearchMatch = activeSearchMatch,
                searchPausedAutoScroll = searchState.isOpen,
                selfId = host.session.selfId,
                mutedIds = mutedIds,
                onToggleBlock = { id, name, isObject, currentlyMuted ->
                    val _ = runConnectedSessionAction(
                        session = host.session,
                        disconnectedMessage = disconnectedMsg,
                        onDisconnected = { commandError = it },
                    ) {
                        if (currentlyMuted) {
                            host.session.unmuteEntity(id, name)
                        } else {
                            host.session.muteEntity(id, name, isObject = isObject)
                        }
                    }
                },
                onOpenProfile = { id, name -> host.openProfile(id, name) },
                onSendIm = { id, name -> openDirectImThread(host, id, name, residentFallback = localResidentFallback) },
                onQuoteReply = { appendQuoteReplyToDraft(host.chatDrafts, ChatDraftKey.Local, it) },
                onMentionSender = { appendMentionSenderToDraft(host.chatDrafts, ChatDraftKey.Local, it) },
                onClipToEvidenceLocker = { target ->
                    val _ = host.clipChatMessageToEvidenceLocker(
                        messageId = target.messageId,
                        senderId = target.senderId,
                        senderName = target.senderName,
                        bodyText = target.bodyText,
                        timestampMs = target.timestampMs,
                        isObject = target.isObject,
                        channelLabel = target.channelLabel,
                    )
                },
                onFocusCamera = { id, name ->
                    handleLookAtResult(
                        focusCameraOnNearbyResident(
                            host = host,
                            residentId = id,
                            fallbackName = name,
                            context = localContext,
                        ),
                    )
                },
                nearbyResidentIds = nearbyResidentIds,
                rlvaAllowsCameraLookup = rlvaAllowsCameraLookup,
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
                resolveAgentName = { agentId ->
                    if (agentId == host.session.selfId || canShowLocalName(agentId)) {
                        host.session.knownName(agentId)
                    } else {
                        null
                    }
                },
                resolveGroupName = { gid -> host.session.groups.value.firstOrNull { it.id == gid }?.name },
                resolveContactSet = { id, isBlocked -> ContactSets.resolve(contactSetState, id, isBlocked) },
                onOpenFullLog = onOpenFullLog,
                translationStates = translationStates,
                onTranslateMessage = { msgId, body ->
                    host.chatTranslationController.translateMessage(
                        messageId = msgId,
                        rawText = body,
                        conversationId = ChatTranslationController.LOCAL_CONVERSATION_ID,
                    )
                },
                onToggleOriginal = { msgId -> host.chatTranslationController.toggleShowOriginal(msgId) },
                queuedMessages = localQueued,
                onCancelQueued = { val _ = host.cancelQueuedChatMessage(it) },
                keywordMatcher = keywordMatcher,
                keywordScope = KeywordAlertScope.LOCAL_CHAT,
                keywordHighlightColor = keywordAlertStyle.spanForeground,
                keywordAlertStyle = keywordAlertStyle,
                headerContent = effectiveHeaderContent,
            )
            val localTypingText = rememberLocalTypingText(
                typingPeers = localTypingPeers,
                redactNames = hideNearbyNames || privacyShield.isActive,
            )
            if (localTypingText != null) {
                ResponsiveReadingChromeContainer {
                    LocalTypingIndicatorRow(
                        text = localTypingText,
                        modifier = Modifier
                            .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.microSpacing)
                            .testTag("local_typing_indicator"),
                    )
                }
            }
            LocalChatComposerSection(
                host = host,
                isConnected = isConnected,
                chatBarCommandLineEnabled = chatBarCommandLineEnabled,
                defaultReplyLanguageCode = defaultReplyLanguageCode,
                queueFullMsg = queueFullMsg,
                commandError = commandError,
                onCommandErrorChange = { commandError = it },
                onSlashStatusAnnouncement = { slashStatusAnnouncement = it },
                onSlashErrorAnnouncement = { slashErrorAnnouncement = it },
            )
        }
    }
}

@Composable
private fun LocalChatLookAtActionRow(
    sourceFilter: LocalChatSourceFilter,
    onSelectSourceFilter: (LocalChatSourceFilter) -> Unit,
    hiddenCount: Int,
    hiddenSearchMatchCount: Int,
    onShowAllSources: () -> Unit,
    enabled: Boolean,
    notice: String?,
    noticeIsError: Boolean,
    onLookAtLastChatter: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current
    val label = stringResource(SocialR.string.social_chat_look_at_last_chatter)
    val filterGroupCd = stringResource(SocialR.string.social_chat_source_filter_group_cd)
    val showAllLabel = stringResource(SocialR.string.social_chat_source_filter_show_all)
    ResponsiveReadingChromeContainer {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = density.sectionSpacing, vertical = density.microSpacing),
            verticalArrangement = Arrangement.spacedBy(density.microSpacing),
        ) {
            ThemedFlowActionRow(
                horizontalSpacing = density.compactSpacing,
                verticalSpacing = density.microSpacing,
                horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                itemVerticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .semantics { contentDescription = filterGroupCd }
                    .testTag("local_chat_source_filter_bar"),
            ) {
                LocalChatSourceFilter.entries.forEach { filter ->
                    val chipLabel = when (filter) {
                        LocalChatSourceFilter.ALL -> stringResource(SocialR.string.social_chat_source_filter_all)
                        LocalChatSourceFilter.RESIDENTS -> stringResource(SocialR.string.social_chat_source_filter_residents)
                        LocalChatSourceFilter.OBJECTS -> stringResource(SocialR.string.social_chat_source_filter_objects)
                    }
                    ThemedChip(
                        onClick = { onSelectSourceFilter(filter) },
                        selected = sourceFilter == filter,
                        role = Role.Tab,
                        contentDescription = chipLabel,
                        label = {
                            Text(
                                text = chipLabel,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("local_chat_source_filter_chip_${filter.wireKey}"),
                    )
                }
                ThemedSurface(
                    onClick = onLookAtLastChatter,
                    enabled = enabled,
                    role = ThemedSurfaceRole.BADGE,
                    containerColor = cs.surfaceContainerHigh,
                    contentColor = cs.secondary,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(look.badgeShape)
                        .semantics {
                            role = Role.Button
                            contentDescription = label
                        }
                        .testTag("local_chat_look_at_last_chatter_button"),
                ) {
                    val contentCs = MaterialTheme.colorScheme
                    Row(
                        modifier = Modifier.padding(
                            horizontal = density.listSpacing,
                            vertical = density.rowVerticalPadding,
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.World.FocusCamera,
                            contentDescription = null,
                            tint = if (enabled) contentCs.secondary else contentCs.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (enabled) contentCs.secondary else contentCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (sourceFilter != LocalChatSourceFilter.ALL && hiddenCount > 0) {
                val hiddenText = if (sourceFilter == LocalChatSourceFilter.RESIDENTS) {
                    pluralStringResource(
                        SocialR.plurals.social_chat_hidden_object_messages,
                        hiddenCount,
                        hiddenCount,
                    )
                } else {
                    pluralStringResource(
                        SocialR.plurals.social_chat_hidden_other_messages,
                        hiddenCount,
                        hiddenCount,
                    )
                }
                LocalChatSourceFilterResetPill(
                    message = hiddenText,
                    actionLabel = showAllLabel,
                    onReset = onShowAllSources,
                    testTag = "local_chat_hidden_messages_pill",
                )
            }
            if (sourceFilter != LocalChatSourceFilter.ALL && hiddenSearchMatchCount > 0) {
                val hiddenSearchText = if (sourceFilter == LocalChatSourceFilter.RESIDENTS) {
                    pluralStringResource(
                        SocialR.plurals.social_chat_search_hidden_object_matches,
                        hiddenSearchMatchCount,
                        hiddenSearchMatchCount,
                    )
                } else {
                    pluralStringResource(
                        SocialR.plurals.social_chat_search_hidden_other_matches,
                        hiddenSearchMatchCount,
                        hiddenSearchMatchCount,
                    )
                }
                LocalChatSourceFilterResetPill(
                    message = hiddenSearchText,
                    actionLabel = showAllLabel,
                    onReset = onShowAllSources,
                    testTag = "local_chat_hidden_search_matches_note",
                )
            }
            if (!notice.isNullOrBlank()) {
                ThemedInlineStatusBanner(
                    message = notice,
                    tone = if (noticeIsError) StatusBadgeTone.ERROR else StatusBadgeTone.NEUTRAL,
                    icon = if (noticeIsError) LinkpointIcons.Status.BadgeAlert else LinkpointIcons.World.FocusCamera,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("local_chat_look_at_notice"),
                )
            }
        }
    }
}

@Composable
private fun LocalChatSourceFilterResetPill(
    message: String,
    actionLabel: String,
    onReset: () -> Unit,
    testTag: String,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current
    val combinedCd = "$message · $actionLabel"
    ThemedSurface(
        onClick = onReset,
        role = ThemedSurfaceRole.BADGE,
        shape = look.badgeShape,
        containerColor = cs.surfaceContainer,
        contentColor = cs.onSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clip(look.badgeShape)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = combinedCd
            }
            .testTag(testTag),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = density.listSpacing,
                    vertical = density.rowVerticalPadding,
                ),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(Modifier.width(density.compactSpacing))
            Text(
                text = actionLabel,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = contentCs.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun LocalChatComposerSection(
    host: ViewerHost,
    isConnected: Boolean,
    chatBarCommandLineEnabled: Boolean,
    defaultReplyLanguageCode: String,
    queueFullMsg: String,
    commandError: String?,
    onCommandErrorChange: (String?) -> Unit,
    onSlashStatusAnnouncement: (String) -> Unit,
    onSlashErrorAnnouncement: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val text by remember(host) {
        host.chatDrafts.draftFlow(ChatDraftKey.Local)
    }.collectAsStateWithLifecycle()
    val range by host.localChatRange.collectAsStateWithLifecycle()
    val oocMode by host.roleplayOocMode.collectAsStateWithLifecycle()
    val oocStyle by host.roleplayOocStyle.collectAsStateWithLifecycle()
    var roleplayStripExpanded by rememberSaveable { mutableStateOf(false) }
    var showPersonaStudio by remember { mutableStateOf(false) }
    var showIcLogExport by rememberSaveable { mutableStateOf(false) }
    var inputFocused by remember { mutableStateOf(false) }
    var replyTranslateEnabled by rememberSaveable { mutableStateOf(false) }
    var replyLanguageCode by rememberSaveable { mutableStateOf(defaultReplyLanguageCode) }
    var showReplyLanguagePicker by rememberSaveable { mutableStateOf(false) }
    val outgoingPreview = rememberOutgoingTranslationPreview(
        host = host,
        enabled = replyTranslateEnabled,
        draftText = text,
        replyLanguageCode = replyLanguageCode,
        isLocalChat = true,
    )
    LaunchedEffect(text, inputFocused, chatBarCommandLineEnabled) {
        val shouldType = inputFocused &&
            text.isNotBlank() &&
            !text.trimStart().startsWith("/") &&
            !isViewerChatBarCommandInput(text, chatBarCommandLineEnabled)
        if (shouldType) {
            host.session.setLocalChatTyping(true)
            delay(TYPING_IDLE_TIMEOUT_MS)
            host.session.setLocalChatTyping(false)
        } else {
            host.session.setLocalChatTyping(false)
        }
    }
    DisposableEffect(host) {
        onDispose {
            host.session.setLocalChatTyping(false)
        }
    }
    if (showReplyLanguagePicker) {
        FeatureSocialHostBridge.modals.TranslationTargetLanguageSheet(
            selectedCode = replyLanguageCode,
            onSelect = { code ->
                replyLanguageCode = code
                showReplyLanguagePicker = false
            },
            onDismiss = { showReplyLanguagePicker = false },
        )
    }
    if (showPersonaStudio) {
        PersonaStudioSheet(
            host = host,
            onDismiss = { showPersonaStudio = false },
            onOpenIcLogExport = {
                showPersonaStudio = false
                showIcLogExport = true
            },
        )
    }
    if (showIcLogExport) {
        ChatLogHistorySheet(
            host = host,
            onDismiss = { showIcLogExport = false },
            initialChannelKey = ChatLogStore.CHANNEL_LOCAL,
            initialIcOnly = true,
        )
    }
    val cs = MaterialTheme.colorScheme
    val activeChannel = resolveActiveChatChannel(text)
    val activeChannelLabel = resolveWorldChatChannelLabel(text, range, context)
    val activeInputDescription = resolveWorldChatInputDescription(text, range, context)
    Composer(
        host = host,
        text = text,
        onText = {
            host.chatDrafts.setDraft(ChatDraftKey.Local, it)
            if (commandError != null) onCommandErrorChange(null)
        },
        hint = if (oocMode) {
            "${oocStyle.open} ${stringResource(FeatureSocialR.string.roleplay_ooc_placeholder)} ${oocStyle.close}"
        } else {
            when (range) {
                LocalChatRange.SAY -> stringResource(FeatureSocialR.string.chat_composer_hint_say)
                LocalChatRange.SHOUT -> stringResource(FeatureSocialR.string.chat_composer_hint_shout)
                LocalChatRange.WHISPER -> stringResource(FeatureSocialR.string.chat_composer_hint_whisper)
            }
        },
        accessibilityLabel = activeInputDescription,
        errorMessage = commandError,
        onFocusChange = { focused ->
            inputFocused = focused
        },
        dictationKey = ChatDraftKey.Local,
        isLocalChat = true,
        canAutoSend = isConnected || host.canQueueOutboundChat(),
        onDictationError = { msg ->
            onCommandErrorChange(msg)
            onSlashErrorAnnouncement(msg)
        },
        replyTranslateEnabled = replyTranslateEnabled,
        onToggleReplyTranslate = { replyTranslateEnabled = !replyTranslateEnabled },
        roleplayStripExpanded = roleplayStripExpanded,
        onToggleRoleplayStrip = { roleplayStripExpanded = !roleplayStripExpanded },
        roleplayStrip = {
            RoleplayChatStrip(
                host = host,
                onOpenPersonaStudio = { showPersonaStudio = true },
                onRollDice = { spec, isPrivate ->
                    val prefix = if (isPrivate) "/roll private " else "/roll "
                    when (val result = dispatchChatOrSlashCommand(host, "$prefix${spec.toNotation()}", range, scope, context = context)) {
                        is SlashCommandDispatchResult.Status -> {
                            onSlashErrorAnnouncement("")
                            onSlashStatusAnnouncement(result.message)
                            onCommandErrorChange(null)
                        }

                        is SlashCommandDispatchResult.Error -> {
                            onSlashErrorAnnouncement(result.message)
                            onCommandErrorChange(result.message)
                        }

                        SlashCommandDispatchResult.ChatSent,
                        SlashCommandDispatchResult.Ignored,
                        -> Unit
                    }
                },
                modifier = Modifier.padding(
                    horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                    vertical = LocalLinkpointDensity.current.microSpacing,
                ),
            )
        },
        previewBanner = if (replyTranslateEnabled || activeChannel != 0) {
            {
                // An explicit nonzero destination must remain visible even when the
                // leading controls collapse into the overflow menu.
                if (activeChannel != 0) {
                    Text(
                        text = activeChannelLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.primary,
                        modifier = Modifier
                            .padding(horizontal = LocalLinkpointDensity.current.listSpacing)
                            .testTag("local_chat_channel_label"),
                    )
                }
                if (replyTranslateEnabled) {
                    OutgoingTranslationPreviewStrip(
                        replyLanguageCode = replyLanguageCode,
                        previewState = outgoingPreview,
                        onPickLanguage = { showReplyLanguagePicker = true },
                        onClose = { replyTranslateEnabled = false },
                    )
                }
            }
        } else {
            null
        },
        leadingOverflowActions = listOf(
            AdaptiveActionItem(
                label = stringResource(
                    FeatureSocialR.string.social_chat_range_switch_cd,
                    stringResource(range.shortLabelRes),
                    stringResource(range.next().shortLabelRes),
                ),
                icon = LinkpointIcons.Comms.GroupNotice,
                onClick = { host.setLocalChatRange(range.next()) },
                testTag = "chat_shout_switch",
            ),
        ),
        leadingControl = {
            val pillShape = LocalLinkpointLook.current.badgeShape
            val pillBg = when (range) {
                LocalChatRange.SAY -> cs.surfaceContainerHigh
                LocalChatRange.SHOUT -> cs.tertiaryContainer
                LocalChatRange.WHISPER -> cs.secondaryContainer
            }
            val pillFg = when (range) {
                LocalChatRange.SAY -> cs.onSurfaceVariant
                LocalChatRange.SHOUT -> cs.onTertiaryContainer
                LocalChatRange.WHISPER -> cs.onSecondaryContainer
            }
            val pillBorder = when (range) {
                LocalChatRange.SAY -> cs.outlineVariant
                LocalChatRange.SHOUT -> cs.tertiary
                LocalChatRange.WHISPER -> cs.secondary
            }
            val nextRange = range.next()
            val rangeLabel = stringResource(range.shortLabelRes)
            val nextRangeLabel = stringResource(nextRange.shortLabelRes)
            val rangeSwitchCd = stringResource(FeatureSocialR.string.social_chat_range_switch_cd, rangeLabel, nextRangeLabel)
            val isNonZeroChannel = activeChannel != 0
            val channelBg = cs.surfaceContainerHighest
            val channelFg = cs.onSurfaceVariant
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                val switchRangeActionLabel = stringResource(FeatureSocialR.string.social_chat_switch_range_action, nextRangeLabel)
                ThemedSurface(
                    onClick = { host.setLocalChatRange(range.next()) },
                    role = ThemedSurfaceRole.BADGE,
                    containerColor = pillBg,
                    border = LocalLinkpointLook.current.borderStroke(pillBorder),
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(pillShape)
                        .semantics {
                            role = Role.Button
                            onClick(label = switchRangeActionLabel, action = null)
                            contentDescription = rangeSwitchCd
                        }
                        .testTag("chat_shout_switch"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Comms.GroupNotice,
                            contentDescription = null,
                            tint = pillFg,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = rangeLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (range != LocalChatRange.SAY) FontWeight.Bold else FontWeight.Medium,
                            color = pillFg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (!isNonZeroChannel) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        containerColor = channelBg,
                        contentColor = channelFg,
                        useDefaultBorder = false,
                        allowBorderlessInBrutalist = false,
                        modifier = Modifier
                            .widthIn(max = 60.dp)
                            .semantics(mergeDescendants = true) {}
                            .testTag("local_chat_channel_label"),
                    ) {
                        Text(
                            text = activeChannelLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = LocalLinkpointDensity.current.microSpacing),
                        )
                    }
                }
            }
        },
    ) { outgoingText ->
        host.session.setLocalChatTyping(false)
        val payload = if (
            replyTranslateEnabled &&
            (outgoingText == text || outgoingPreview.sourceText == outgoingText.trim()) &&
            !isViewerChatBarCommandInput(outgoingText, chatBarCommandLineEnabled) &&
            !outgoingPreview.isExcluded &&
            !outgoingPreview.translatedText.isNullOrBlank()
        ) {
            outgoingPreview.translatedText ?: outgoingText
        } else {
            outgoingText
        }
        if (host.canQueueOutboundChat()) {
            val parsed = parseViewerSlashCommand(
                raw = payload,
                range = range,
                commandLineEnabled = chatBarCommandLineEnabled,
            )
            if (parsed is SlashCommandAction.SendChat && parsed.channel == 0) {
                val enqueued = host.enqueueLocalChat(
                    text = parsed.message,
                    chatType = parsed.chatType,
                    channel = parsed.channel,
                )
                if (enqueued != null) {
                    onSlashErrorAnnouncement("")
                    onCommandErrorChange(null)
                    recordSentAndClearDraft(host, ChatDraftKey.Local, outgoingText)
                } else {
                    onSlashErrorAnnouncement(queueFullMsg)
                    onCommandErrorChange(queueFullMsg)
                }
                return@Composer
            }
        }
        when (val result = dispatchChatOrSlashCommand(host, payload, range, scope, context = context)) {
            SlashCommandDispatchResult.Ignored -> {
                onCommandErrorChange(
                    validateSlashCommandError(
                        raw = outgoingText,
                        range = range,
                        commandLineEnabled = chatBarCommandLineEnabled,
                        context = context,
                    ),
                )
            }

            SlashCommandDispatchResult.ChatSent -> {
                onSlashErrorAnnouncement("")
                onCommandErrorChange(null)
                recordSentAndClearDraft(host, ChatDraftKey.Local, outgoingText)
            }

            is SlashCommandDispatchResult.Status -> {
                onSlashErrorAnnouncement("")
                onSlashStatusAnnouncement(result.message)
                onCommandErrorChange(null)
                recordSentAndClearDraft(host, ChatDraftKey.Local, outgoingText)
            }

            is SlashCommandDispatchResult.Error -> {
                onSlashErrorAnnouncement(result.message)
                onCommandErrorChange(result.message)
                if (result.clearInput) host.chatSentHistory.record(ChatDraftKey.Local, outgoingText)
                if (result.clearInput) host.chatDrafts.clear(ChatDraftKey.Local)
            }
        }
    }
}
