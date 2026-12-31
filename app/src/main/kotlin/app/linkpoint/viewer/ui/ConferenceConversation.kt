package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.ConferenceSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.tools.ContactSets
import app.linkpoint.viewer.ChatConversationKey
import app.linkpoint.viewer.ChatDraftKey
import app.linkpoint.viewer.ChatNavigationStateStore
import app.linkpoint.viewer.KeywordAlertMatcher
import app.linkpoint.viewer.KeywordAlertScope
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.HeadStyle
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalDyslexiaReadingModeEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.CompactChromeAdaptiveList
import app.linkpoint.viewer.ui.components.InlineTranscriptSearchBar
import app.linkpoint.viewer.ui.components.KeywordAlertBadge
import app.linkpoint.viewer.ui.components.LinkifiedMessageText
import app.linkpoint.viewer.ui.components.LinkpointInlineStatusBanner
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.PipBoyTerminalLogRow
import app.linkpoint.viewer.ui.components.ResponsiveLazyColumn
import app.linkpoint.viewer.ui.components.ResponsiveReadingChromeContainer
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.SearchableTranscriptItem
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.TranscriptJumpToBottomOverlay
import app.linkpoint.viewer.ui.components.TranscriptScrollItem
import app.linkpoint.viewer.ui.components.TranscriptSearchField
import app.linkpoint.viewer.ui.components.TranscriptSearchHeaderButton
import app.linkpoint.viewer.ui.components.buildSearchHighlightedText
import app.linkpoint.viewer.ui.components.computeTranscriptSearchMatches
import app.linkpoint.viewer.ui.components.rememberPersistedTranscriptSearchState
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import app.linkpoint.viewer.ui.components.rememberTranscriptAutoScrollState
import app.linkpoint.viewer.ui.components.transcriptSearchKeyShortcuts
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Pure thread-title resolver for 1-to-1 IM conversations so unreplied outgoing threads
 * display the resolved recipient name instead of the local resident's own name.
 */
internal fun resolveImThreadTitle(
    threadEntries: List<ChatEntry>,
    otherId: UUID?,
    knownNames: Map<UUID, String>,
    friends: List<app.linkpoint.core.model.Friend>,
): String = threadEntries.lastOrNull { !it.outgoing }?.fromName?.takeIf { it.isNotBlank() }
    ?: threadEntries.lastOrNull { !it.peerName.isNullOrBlank() }?.peerName
    ?: otherId?.let { knownNames[it] }?.takeIf { it.isNotBlank() }
    ?: otherId?.let { id -> friends.firstOrNull { it.id == id }?.name }?.takeIf { it.isNotBlank() }
    ?: "—"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConferenceInvitationBanner(
    invite: PendingOffer.ConferenceInvitation,
    onJoin: () -> Unit,
    onDecline: () -> Unit,
    modifier: Modifier = Modifier,
    hideNames: Boolean = false,
    residentFallback: String = "Resident",
) {
    val inviterLabel = if (hideNames) residentFallback else invite.fromName.ifBlank { "—" }
    ThemedToolPanel(
        title = invite.sessionName.ifBlank { stringResource(R.string.chat_conference_invite_title) },
        subtitle = stringResource(R.string.chat_conference_invite_from, LocaleFormatters.isolateBidi(inviterLabel)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("conference_invite_banner_${invite.sessionId}"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (invite.text.isNotBlank()) {
                Text(
                    text = invite.text,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            AdaptiveActionButtonGroup(
                modifier = Modifier.fillMaxWidth(),
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            ) { itemModifier ->
                ThemedButton(
                    onClick = onJoin,
                    modifier = itemModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("conference_invite_join_${invite.sessionId}"),
                ) {
                    Text(stringResource(R.string.chat_conference_join))
                }
                ThemedButton(
                    onClick = onDecline,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = itemModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("conference_invite_decline_${invite.sessionId}"),
                ) {
                    Text(stringResource(R.string.chat_conference_decline))
                }
            }
        }
    }
}

@Composable
internal fun imThreadOverflowLabel(peerName: String, hasPendingLure: Boolean): String = if (hasPendingLure) stringResource(R.string.social_chat_im_chip_pending_tp, peerName) else peerName

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConferenceConversationView(
    host: ViewerHost,
    conference: ConferenceSession,
    entries: List<ConferenceChatEntry>,
    mutedIds: Set<UUID>,
    knownNames: Map<UUID, String>,
    onBack: () -> Unit,
    onLeave: () -> Unit,
    modifier: Modifier = Modifier,
    chatNavigationState: ChatNavigationStateStore = host.chatNavigationState,
    onOpenFullLog: (() -> Unit)? = null,
    onSearchOlderLogs: ((query: String) -> Unit)? = null,
) {
    ChatDraftRecompositionHooks.onConferencePaneComposed?.invoke()
    val chatLogsEnabled by host.chatLogsEnabled.collectAsStateWithLifecycle()
    val confContactSetState by host.contactSetState.collectAsStateWithLifecycle()
    val chatDisplayPrefs = rememberChatDisplayPrefs(host)
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val hideNames = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canShowNames()
    }
    val residentFallback = stringResource(R.string.social_people_radar_legend_resident)
    val conferenceDraftKey = ChatDraftKey.Conference(conference.sessionId)
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    var showRoster by rememberSaveable(conference.sessionId) { mutableStateOf(false) }
    var showAddParticipantsSheet by rememberSaveable(conference.sessionId) { mutableStateOf(false) }
    var isInvitingParticipants by remember(conference.sessionId) { mutableStateOf(false) }
    var conferenceInviteFeedback by remember(conference.sessionId) {
        mutableStateOf<AsyncActionFeedback>(AsyncActionFeedback.Idle)
    }
    val conferenceScope = rememberCoroutineScope()
    val conferenceContext = LocalContext.current
    val keywordAlertConfig by host.keywordAlertConfig.collectAsStateWithLifecycle()
    val keywordMatcher = remember(keywordAlertConfig, host.session.selfName) {
        KeywordAlertMatcher.compile(keywordAlertConfig, host.session.selfName)
    }
    val look = LocalLinkpointLook.current
    val keywordAlertStyle = resolveKeywordAlertStyle(
        style = keywordAlertConfig.highlightStyle,
        baseSurface = look.cardSurface,
    )
    val keywordAlertStateA11y = stringResource(R.string.chat_keyword_alert_state_a11y)
    val visibleEntries = remember(entries, mutedIds) {
        entries.filter { e -> e.fromId == null || e.fromId !in mutedIds }
    }
    val conferenceConversationKey = ChatConversationKey.Conference(conference.sessionId)
    val persistedList = rememberPersistedChatListState(chatNavigationState, conferenceConversationKey)
    val listState = persistedList.listState
    val confSearchState = rememberPersistedTranscriptSearchState(chatNavigationState, conferenceConversationKey)
    val reducedMotion = rememberReducedMotionEnabled()
    val confSearchableItems = remember(visibleEntries, confContactSetState, mutedIds, hideNames, residentFallback, host.session.selfId) {
        visibleEntries.mapIndexed { idx, line ->
            val senderId = line.fromId
            val isMuted = senderId != null && senderId in mutedIds
            val redactSender = hideNames && !line.outgoing && senderId != host.session.selfId
            val resolvedSenderSet = if (!redactSender && !line.outgoing && senderId != null) {
                ContactSets.resolve(confContactSetState, senderId, isBlocked = isMuted)
            } else {
                null
            }
            val senderLabel = if (redactSender) {
                residentFallback
            } else {
                resolvedSenderSet?.displayName(line.fromName) ?: line.fromName
            }
            SearchableTranscriptItem(
                messageIndex = idx,
                messageId = line.id,
                senderHeader = senderLabel,
                displayBody = line.text,
            )
        }
    }
    val confSearchMatches = remember(confSearchableItems, confSearchState.query, confSearchState.isOpen) {
        if (confSearchState.isOpen) {
            computeTranscriptSearchMatches(confSearchableItems, confSearchState.query)
        } else {
            emptyList()
        }
    }
    LaunchedEffect(confSearchState.isOpen, confSearchState.query, confSearchMatches) {
        confSearchState.syncMatches(confSearchMatches)
    }
    val activeConfSearchMatch = confSearchMatches.getOrNull(confSearchState.activeMatchIndex)
    val activeConfSearchMessageIndex = activeConfSearchMatch?.messageIndex
    LaunchedEffect(confSearchState.isOpen, confSearchState.navigationRevision, activeConfSearchMessageIndex) {
        val targetIndex = activeConfSearchMessageIndex ?: return@LaunchedEffect
        if (confSearchState.isOpen && targetIndex in visibleEntries.indices) {
            if (reducedMotion) {
                listState.scrollToItem(targetIndex)
            } else {
                listState.animateScrollToItem(targetIndex)
            }
        }
    }
    val scrollItems = remember(visibleEntries) {
        visibleEntries.map { TranscriptScrollItem(id = it.id, isOutgoing = it.outgoing) }
    }
    val autoScroll = rememberTranscriptAutoScrollState(
        listState = listState,
        items = scrollItems,
        conversationKey = conference.sessionId,
        paused = confSearchState.isOpen,
        initialAtBottom = persistedList.initialAtBottom,
    )

    var showConferenceOverflowMenu by remember(conference.sessionId) { mutableStateOf(false) }
    val shellHeaderController = LocalShellSubscreenHeaderController.current
    val inSplitCockpitPane = LocalInSplitCockpitPane.current
    val hostHeaderInShell = shellHeaderController != null && !inSplitCockpitPane
    val conferenceSubtitle = pluralStringResource(
        R.plurals.chat_conference_participant_count,
        conference.participantIds.size,
        conference.participantIds.size,
    )
    val conferenceBackCd = stringResource(R.string.chat_action_back_cd)
    val conferenceMoreCd = stringResource(R.string.tab_more)
    val currentOnBack by rememberUpdatedState(onBack)
    val currentOnLeave by rememberUpdatedState(onLeave)
    val currentOnOpenFullLog by rememberUpdatedState(onOpenFullLog)
    val conferenceOverflowMenuButton: @Composable () -> Unit = {
        Box {
            ThemedIconButton(
                onClick = { showConferenceOverflowMenu = true },
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("conference_header_more_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.MoreVertical,
                    contentDescription = conferenceMoreCd,
                )
            }
            ThemedDropdownMenu(
                expanded = showConferenceOverflowMenu,
                onDismissRequest = { showConferenceOverflowMenu = false },
                modifier = Modifier.testTag("conference_header_more_menu"),
            ) {
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(R.string.chat_conference_add_participants)) },
                    leadingIcon = {
                        Icon(LinkpointIcons.Avatar.AddFriend, contentDescription = null)
                    },
                    enabled = isConnected,
                    onClick = {
                        showConferenceOverflowMenu = false
                        showAddParticipantsSheet = true
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("conference_add_participants_menu_item"),
                )
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(R.string.chat_conference_roster)) },
                    leadingIcon = {
                        Icon(LinkpointIcons.Avatar.NearbyGroup, contentDescription = null)
                    },
                    onClick = {
                        showConferenceOverflowMenu = false
                        showRoster = true
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("conference_roster_button"),
                )
                val openLogsCallback = currentOnOpenFullLog
                if (openLogsCallback != null) {
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(R.string.social_presence_and_logs_chat_im_logs)) },
                        leadingIcon = {
                            Icon(LinkpointIcons.Nav.History, contentDescription = null)
                        },
                        onClick = {
                            showConferenceOverflowMenu = false
                            openLogsCallback()
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("conference_overflow_logs_item"),
                    )
                }
                ThemedDropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(R.string.chat_conference_leave),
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
                        showConferenceOverflowMenu = false
                        currentOnLeave()
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("conference_leave_button"),
                )
            }
        }
    }
    DisposableEffect(
        shellHeaderController,
        hostHeaderInShell,
        conference.sessionId,
        conference.title,
        conferenceSubtitle,
        conferenceBackCd,
        conferenceMoreCd,
        confSearchState.isOpen,
        isConnected,
        onOpenFullLog != null,
    ) {
        if (hostHeaderInShell) {
            shellHeaderController.set(
                "chat_conference",
                ShellSubscreenHeader(
                    title = conference.title,
                    subtitle = conferenceSubtitle,
                    onBack = { currentOnBack() },
                    backContentDescription = conferenceBackCd,
                    backButtonTestTag = "conference_header_back_button",
                    extraActions = {
                        TranscriptSearchHeaderButton(
                            isOpen = confSearchState.isOpen,
                            onClick = { confSearchState.toggle() },
                            testTag = "conference_search_button",
                        )
                        conferenceOverflowMenuButton()
                    },
                ),
            )
        } else {
            shellHeaderController?.set("chat_conference", null)
        }
        onDispose {
            shellHeaderController?.set("chat_conference", null)
        }
    }

    Column(
        modifier = modifier
            .transcriptSearchKeyShortcuts(
                isOpen = confSearchState.isOpen,
                onOpen = { confSearchState.open() },
                onClose = { confSearchState.close() },
            )
            .testTag("conference_session_view"),
    ) {
        if (!hostHeaderInShell) {
            ResponsiveReadingChromeContainer {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(end = LocalLinkpointDensity.current.textButtonHorizontalPadding)
                        .testTag("conference_thread_header"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                ) {
                    ThemedIconButton(
                        onClick = onBack,
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(LinkpointIcons.Nav.Back, conferenceBackCd)
                    }
                    Column(Modifier.weight(1f)) {
                        val confTitleStyle = if (look.look.head == HeadStyle.EDITORIAL) {
                            LayoutPacks.editorialMastheadTitleStyle(LocalLinkpointLayout.current, MaterialTheme.typography)
                        } else {
                            MaterialTheme.typography.titleMedium
                        }
                        Text(
                            text = conference.title,
                            style = confTitleStyle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = conferenceSubtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    TranscriptSearchHeaderButton(
                        isOpen = confSearchState.isOpen,
                        onClick = { confSearchState.toggle() },
                        testTag = "conference_search_button",
                    )
                    conferenceOverflowMenuButton()
                }
            }
            ThemedHorizontalDivider()
        }
        ResponsiveReadingChromeContainer {
            LinkpointInlineStatusBanner(
                feedback = conferenceInviteFeedback,
                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = 4.dp),
                onDismiss = { conferenceInviteFeedback = AsyncActionFeedback.Idle },
                testTag = "conference_invite_feedback_banner",
            )
        }
        InlineTranscriptSearchBar(
            visible = confSearchState.isOpen,
            query = confSearchState.query,
            onQueryChange = confSearchState::updateQuery,
            activeMatchIndex = confSearchState.activeMatchIndex,
            totalMatches = confSearchMatches.size,
            onPrevious = { confSearchState.previousMatch(confSearchMatches.size) },
            onNext = { confSearchState.nextMatch(confSearchMatches.size) },
            onClose = { confSearchState.close() },
            worldInput = host.worldInput,
            testTagPrefix = "conference",
            showSearchOlderLogs = chatLogsEnabled && onSearchOlderLogs != null,
            onSearchOlderLogs = onSearchOlderLogs?.let { handoff ->
                { handoff(confSearchState.query) }
            },
        )

        if (visibleEntries.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LinkpointStateBlock(
                    message = stringResource(R.string.chat_conference_empty_transcript),
                    modifier = Modifier.fillMaxSize(),
                )
            }
        } else {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                ResponsiveLazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    state = listState,
                    contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                ) {
                    items(visibleEntries, key = { it.id }) { line ->
                        val locale = LocalConfiguration.current.locales.get(0)
                            ?: LocaleFormatters.defaultLocale()
                        val ts = remember(
                            line.timestampMs,
                            chatDisplayPrefs.showChatTimestamps,
                            chatDisplayPrefs.showChatTimestampSeconds,
                            chatDisplayPrefs.clockDisplayMode,
                            locale,
                        ) {
                            formatChatTimestamp(
                                timestampMs = line.timestampMs,
                                showTimestamps = chatDisplayPrefs.showChatTimestamps,
                                showSeconds = chatDisplayPrefs.showChatTimestampSeconds,
                                clockDisplayMode = chatDisplayPrefs.clockDisplayMode,
                                locale = locale,
                            )
                        }
                        val confMutedIds by host.session.mutedIds.collectAsStateWithLifecycle()
                        val lineSenderId = line.fromId
                        val lineIsMuted = lineSenderId != null && lineSenderId in confMutedIds
                        val redactSender = hideNames && !line.outgoing && lineSenderId != host.session.selfId
                        val resolvedSenderSet = if (!redactSender && !line.outgoing && lineSenderId != null) {
                            ContactSets.resolve(confContactSetState, lineSenderId, isBlocked = lineIsMuted)
                        } else {
                            null
                        }
                        val senderLabel = if (redactSender) {
                            residentFallback
                        } else {
                            resolvedSenderSet?.displayName(line.fromName) ?: line.fromName
                        }
                        val activeConfSearchQuery = if (confSearchState.isOpen) confSearchState.query else ""
                        val isActiveSearchMessage = activeConfSearchMatch != null && activeConfSearchMatch.messageId == line.id
                        val activeSenderOccurrence = if (
                            isActiveSearchMessage && activeConfSearchMatch.field == TranscriptSearchField.SENDER
                        ) {
                            activeConfSearchMatch.occurrenceIndex
                        } else {
                            null
                        }
                        val activeBodyOccurrence = if (
                            isActiveSearchMessage && activeConfSearchMatch.field == TranscriptSearchField.BODY
                        ) {
                            activeConfSearchMatch.occurrenceIndex
                        } else {
                            null
                        }
                        val isKeywordMatch = remember(line.id, line.text, line.outgoing, keywordMatcher) {
                            !line.outgoing && keywordMatcher.matches(line.text, KeywordAlertScope.PRIVATE_IM)
                        }
                        val confCs = MaterialTheme.colorScheme
                        val look = LocalLinkpointLook.current
                        val rowVisuals = resolveChatTranscriptRowVisuals(
                            look = look,
                            colorScheme = confCs,
                            resolvedAlertStyle = keywordAlertStyle,
                            isKeywordMatch = isKeywordMatch,
                            isHistorical = false,
                            isOutgoing = line.outgoing,
                            isActiveSearchMessage = isActiveSearchMessage,
                        )
                        val rowSurfaceStyle = rowVisuals.surfaceStyle
                        val cardSurface = when {
                            rowSurfaceStyle.containerColor == Color.Transparent -> confCs.surface
                            rowSurfaceStyle.containerColor.alpha < 1f -> rowSurfaceStyle.containerColor.compositeOver(confCs.surface)
                            else -> rowSurfaceStyle.containerColor
                        }
                        val senderTint = if (!lineIsMuted && resolvedSenderSet?.colorArgb != null) {
                            rememberContrastSafeContactColor(
                                colorArgb = resolvedSenderSet.colorArgb!!,
                                surface = cardSurface,
                            )
                        } else if (look.isCommandPromptChrome) {
                            ColorContrast.ensureMinContrast(
                                fg = if (line.outgoing) confCs.primary else confCs.onSurface,
                                bg = cardSurface,
                                minRatio = ColorContrast.textFloor(look.highContrast),
                            )
                        } else {
                            confCs.primary
                        }
                        val highlightedSender = buildSearchHighlightedText(
                            text = senderLabel,
                            searchQuery = activeConfSearchQuery,
                            activeOccurrenceIndex = activeSenderOccurrence,
                        )
                        val primarySet = resolvedSenderSet?.primarySet
                        val dyslexiaReadingModeEnabled = LocalDyslexiaReadingModeEnabled.current
                        val messageBodyStyle = (
                            if (look.isCommandPromptChrome && !dyslexiaReadingModeEnabled) {
                                MaterialTheme.typography.bodyMedium.copy(fontFamily = look.monoFontFamily)
                            } else {
                                MaterialTheme.typography.bodyMedium
                            }
                            ).scaledBy(
                            chatFontSize = chatDisplayPrefs.chatFontSize,
                            dyslexiaReadingModeEnabled = dyslexiaReadingModeEnabled,
                        )
                        if (look.isCommandPromptChrome) {
                            val terminalBorderColor = resolveTranscriptBubbleBorder(
                                colorScheme = confCs,
                                resolvedAlertStyle = keywordAlertStyle,
                                isKeywordMatch = isKeywordMatch,
                                isHistorical = false,
                                isOutgoing = line.outgoing,
                                isCommandPromptChrome = true,
                                highContrast = look.highContrast,
                                brutalist = look.chromeProfile == ChromeProfile.BRUTALIST,
                            )
                            PipBoyTerminalLogRow(
                                formattedTime = ts,
                                highlightedSender = highlightedSender,
                                senderColor = senderTint,
                                isOutgoing = line.outgoing,
                                isHistorical = false,
                                isKeywordMatch = isKeywordMatch,
                                isActiveSearchMessage = isActiveSearchMessage,
                                containerColor = rowSurfaceStyle.containerColor,
                                borderColor = terminalBorderColor,
                                border = rowSurfaceStyle.border,
                                keywordAlertStateA11y = keywordAlertStateA11y,
                                rowTestTag = "conference_message_row_${line.id}",
                                badges = {
                                    if (!lineIsMuted && primarySet != null) {
                                        ContactSetBadge(
                                            set = primarySet,
                                            modifier = Modifier.testTag("conference_set_badge_${line.id}"),
                                        )
                                    }
                                    if (isKeywordMatch) {
                                        KeywordAlertBadge(
                                            style = keywordAlertStyle,
                                            modifier = Modifier.testTag("conference_keyword_alert_badge_${line.id}"),
                                        )
                                    }
                                },
                                bodyContent = {
                                    LinkifiedMessageText(
                                        messageId = line.id,
                                        rawText = line.text,
                                        onLinkClick = { uri -> host.handleViewerUri(uri, sourceLabel = line.fromName) },
                                        style = messageBodyStyle,
                                        color = rowVisuals.effectiveBodyColor,
                                        resolveAgentName = { host.session.knownName(it) },
                                        resolveGroupName = { gid -> host.session.groups.value.firstOrNull { it.id == gid }?.name },
                                        keywordMatcher = if (!line.outgoing) keywordMatcher else null,
                                        keywordScope = KeywordAlertScope.PRIVATE_IM,
                                        keywordHighlightColor = keywordAlertStyle.spanForeground,
                                        keywordAlertStyle = keywordAlertStyle,
                                        searchQuery = activeConfSearchQuery,
                                        activeSearchOccurrenceIndex = activeBodyOccurrence,
                                    )
                                },
                            )
                        } else {
                            ThemedCard(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(look.cardShape)
                                    .chatTranscriptRowDecoration(rowSurfaceStyle)
                                    .semantics {
                                        if (isKeywordMatch) {
                                            stateDescription = keywordAlertStateA11y
                                        }
                                    }
                                    .testTag("conference_message_row_${line.id}"),
                                containerColor = rowSurfaceStyle.containerColor,
                                border = rowSurfaceStyle.border,
                                useDefaultBorder = rowSurfaceStyle.useDefaultBorder,
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = rowSurfaceStyle.startAccentBarWidth),
                                    verticalArrangement = Arrangement.spacedBy(2.dp), // guardrail-allow-literal-spacing: tight micro-gap between sender header and message body
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = highlightedSender,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = senderTint,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false),
                                        )
                                        if (!lineIsMuted && primarySet != null) {
                                            ContactSetBadge(
                                                set = primarySet,
                                                modifier = Modifier.testTag("conference_set_badge_${line.id}"),
                                            )
                                        }
                                        if (isKeywordMatch) {
                                            KeywordAlertBadge(
                                                style = keywordAlertStyle,
                                                modifier = Modifier.testTag("conference_keyword_alert_badge_${line.id}"),
                                            )
                                        }
                                        if (ts != null) {
                                            Spacer(Modifier.weight(1f))
                                            Text(
                                                text = ts,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                softWrap = false,
                                            )
                                        }
                                    }
                                    LinkifiedMessageText(
                                        messageId = line.id,
                                        rawText = line.text,
                                        onLinkClick = { uri -> host.handleViewerUri(uri, sourceLabel = line.fromName) },
                                        style = messageBodyStyle,
                                        color = rowVisuals.effectiveBodyColor,
                                        resolveAgentName = { host.session.knownName(it) },
                                        resolveGroupName = { gid -> host.session.groups.value.firstOrNull { it.id == gid }?.name },
                                        keywordMatcher = if (!line.outgoing) keywordMatcher else null,
                                        keywordScope = KeywordAlertScope.PRIVATE_IM,
                                        keywordHighlightColor = keywordAlertStyle.spanForeground,
                                        keywordAlertStyle = keywordAlertStyle,
                                        searchQuery = activeConfSearchQuery,
                                        activeSearchOccurrenceIndex = activeBodyOccurrence,
                                    )
                                }
                            }
                        }
                    }
                }
                TranscriptJumpToBottomOverlay(
                    visible = autoScroll.showJumpPill,
                    unreadBelowCount = autoScroll.unreadBelowCount,
                    onClick = autoScroll.jumpToBottom,
                    testTag = "conference_jump_to_bottom_pill",
                )
            }
        }

        ConferenceChatComposerSection(
            host = host,
            conference = conference,
            conferenceDraftKey = conferenceDraftKey,
        )
    }

    if (showRoster) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
        val activeLocale = LocalConfiguration.current.locales.get(0)
            ?: LocaleFormatters.defaultLocale()
        val participants = remember(conference.participantIds, conference.participantNames, knownNames, activeLocaleTags, activeLocale, hideNames, residentFallback, host.session.selfId) {
            conference.participantIds
                .map { pid ->
                    val resolved = if (hideNames && pid != host.session.selfId) {
                        residentFallback
                    } else {
                        conference.participantNames[pid]?.takeIf { it.isNotBlank() && it != "—" }
                            ?: knownNames[pid]?.takeIf { it.isNotBlank() }
                            ?: "—"
                    }
                    pid to resolved
                }
                .sortedWith(
                    compareBy<Pair<UUID, String>, String>(LocaleFormatters.stringComparator(locale = activeLocale)) { it.second }
                        .thenBy { it.first },
                )
        }
        ThemedBottomSheet(
            onDismissRequest = { showRoster = false },
            sheetState = sheetState,
            title = stringResource(R.string.chat_conference_roster_title),
            subtitle = pluralStringResource(
                R.plurals.chat_conference_participant_count,
                participants.size,
                participants.size,
            ),
            onClose = { showRoster = false },
            scrollableBody = false,
            modifier = Modifier.testTag("conference_roster_sheet"),
            archetype = AdaptiveSheetArchetype.CONTENT_READER,
            footer = {
                ThemedButton(
                    onClick = {
                        showRoster = false
                        showAddParticipantsSheet = true
                    },
                    enabled = isConnected,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("conference_roster_add_participant_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Avatar.AddFriend,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                    Text(stringResource(R.string.chat_conference_add_participant))
                }
            },
        ) {
            val isUnifiedScroll = LocalCompactChromeUnifiedScroll.current
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (!isUnifiedScroll) Modifier.weight(1f, fill = false) else Modifier)
                    .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
            ) {
                if (participants.isEmpty()) {
                    Text(
                        text = stringResource(R.string.chat_conference_roster_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    CompactChromeAdaptiveList(
                        items = participants,
                        key = { it.first },
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (!isUnifiedScroll) {
                                    Modifier.adaptiveSheetListHeight(
                                        columnScope = this,
                                        phoneMaxHeight = 360.dp,
                                        useWeightOnBottomSheet = true,
                                    )
                                } else {
                                    Modifier
                                },
                            )
                            .testTag("conference_roster_list"),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) { (pid, pname) ->
                        SafeListItem(
                            containerColor = Color.Transparent,
                            leadingContent = {
                                Icon(LinkpointIcons.Avatar.Profile, contentDescription = null)
                            },
                            headlineContent = {
                                Text(
                                    text = pname,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier.testTag("conference_roster_member_$pid"),
                            role = Role.Button,
                            onClick = {
                                showRoster = false
                                host.openProfile(pid, pname)
                            },
                        )
                    }
                }
            }
        }
    }

    if (showAddParticipantsSheet) {
        val inviteActionZero = stringResource(R.string.chat_conference_invite_action)
        val inviteFailedFallback = stringResource(R.string.chat_conference_invite_failed)
        ConferenceParticipantPickerSheet(
            host = host,
            isConnected = isConnected,
            title = stringResource(R.string.chat_conference_add_participants),
            subtitle = stringResource(R.string.chat_conference_add_participants_subtitle),
            confirmLabel = { count ->
                if (count <= 0) {
                    inviteActionZero
                } else {
                    conferenceContext.getString(R.string.chat_conference_invite_action_count, count)
                }
            },
            excludedIds = conference.participantIds,
            isSubmitting = isInvitingParticipants,
            onDismiss = { showAddParticipantsSheet = false },
            onConfirm = { selectedIds ->
                if (isInvitingParticipants) return@ConferenceParticipantPickerSheet
                isInvitingParticipants = true
                val _ = conferenceScope.launch {
                    val result = try {
                        host.session.inviteToConferenceSession(conference.sessionId, selectedIds)
                    } finally {
                        isInvitingParticipants = false
                    }
                    showAddParticipantsSheet = false
                    conferenceInviteFeedback = if (result.ok) {
                        AsyncActionFeedback.Success(
                            conferenceContext.resources.getQuantityString(
                                R.plurals.chat_conference_invite_sent,
                                selectedIds.size,
                                selectedIds.size,
                            ),
                        )
                    } else {
                        AsyncActionFeedback.Error(
                            result.errorDetail?.takeIf { it.isNotBlank() } ?: inviteFailedFallback,
                        )
                    }
                }
            },
        )
    }
}

@Composable
private fun ConferenceChatComposerSection(
    host: ViewerHost,
    conference: ConferenceSession,
    conferenceDraftKey: ChatDraftKey.Conference,
) {
    val text by remember(host, conferenceDraftKey) {
        host.chatDrafts.draftFlow(conferenceDraftKey)
    }.collectAsStateWithLifecycle()
    var conferenceError by remember(conference.sessionId) { mutableStateOf<String?>(null) }
    val rlvaImRestrictedMsg = stringResource(R.string.core_notice_rlva_im_restricted)
    Composer(
        host = host,
        text = text,
        onText = {
            host.chatDrafts.setDraft(conferenceDraftKey, it)
            if (conferenceError != null) conferenceError = null
        },
        hint = stringResource(R.string.chat_message_hint, LocaleFormatters.isolateBidi(conference.title)),
        errorMessage = conferenceError,
        dictationKey = conferenceDraftKey,
        canAutoSend = true,
        onDictationError = { conferenceError = it },
    ) { outgoingText ->
        val _ = dispatchConferenceChatWithRlvaGuard(
            host = host,
            conferenceSessionId = conference.sessionId,
            outgoingText = outgoingText,
            draftKey = conferenceDraftKey,
            rlvaImRestrictedMsg = rlvaImRestrictedMsg,
            onError = { conferenceError = it },
        )
    }
}
